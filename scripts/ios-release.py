#!/usr/bin/env python3
"""Steps and checks for .github/workflows/testflight.yml, so something wrong fails early and says why.

  ios-release.py firebase <GoogleService-Info.plist>
  ios-release.py entitlements <Toka.entitlements> <out>   what the released app may do, filled in
  ios-release.py options <ExportOptions.plist>            how to sign it
  ios-release.py app <Toka.app>                           checks the built app
  ios-release.py ipa <export-dir>                         checks the signed one
"""
import os, plistlib, subprocess, sys, tempfile, zipfile
from pathlib import Path

BUNDLE = "dev.serika.toka"
TEAM = os.environ.get("APPLE_TEAM_ID", "B648X59JCQ")


def fail(message):
    print(f"::error::{message}")
    sys.exit(1)


def firebase(path):
    info = plistlib.loads(Path(path).read_bytes())
    if info.get("BUNDLE_ID") != BUNDLE:
        fail(f"GoogleService-Info.plist is for {info.get('BUNDLE_ID')}, not for {BUNDLE}.")
    print(f"Firebase project {info.get('PROJECT_ID')}")


def entitlements(source, out):
    ent = plistlib.loads(Path(source).read_bytes().replace(b"$(APS_ENVIRONMENT)", b"production"))
    ent["application-identifier"] = f"{TEAM}.{BUNDLE}"
    ent["com.apple.developer.team-identifier"] = TEAM
    Path(out).write_bytes(plistlib.dumps(ent))


def options(out):
    Path(out).write_bytes(plistlib.dumps({
        "method": "app-store-connect", "destination": "export", "teamID": TEAM, "signingStyle": "automatic",
        "uploadSymbols": True, "manageAppVersionAndBuildNumber": False,
    }))


def look(app, parts):
    info = plistlib.loads((app / "Info.plist").read_bytes())
    if (info["CFBundleIdentifier"], info["CFBundleVersion"]) != (BUNDLE, os.environ["IOS_BUILD_NUMBER"]):
        fail(f"This is {info['CFBundleIdentifier']} build {info['CFBundleVersion']}.")
    if info.get("UIDeviceFamily") != [1]:
        fail(f"The app isn't for iPhone only: {info.get('UIDeviceFamily')}")
    for part in ("Assets.car", "Inter.ttf", "PrivacyInfo.xcprivacy", *parts):
        if not (app / part).exists():
            fail(f"{part} is missing from the app.")
    ent = plistlib.loads(subprocess.run(["codesign", "-d", "--entitlements", ":-", str(app)], capture_output=True, check=True).stdout)
    if ent.get("aps-environment") != "production" or not ent.get("com.apple.developer.associated-domains"):
        fail(f"The app lacks notifications or its links: {ent}")
    if ent.get("application-identifier") != f"{TEAM}.{BUNDLE}":
        fail(f"The app is signed as {ent.get('application-identifier')}.")
    print(f"Toka {info['CFBundleShortVersionString']} ({info['CFBundleVersion']}) is ready")


def built(app):
    look(Path(app), ())


def ipa(folder):
    found = list(Path(folder).glob("*.ipa"))
    if len(found) != 1:
        fail(f"Expected one IPA, found {len(found)}.")
    with tempfile.TemporaryDirectory() as tmp:
        zipfile.ZipFile(found[0]).extractall(tmp)
        look(next(Path(tmp, "Payload").glob("*.app")), ("GoogleService-Info.plist", "embedded.mobileprovision"))
    found[0].rename(os.environ["IPA"])


{"firebase": firebase, "entitlements": entitlements, "options": options, "app": built, "ipa": ipa}[sys.argv[1]](*sys.argv[2:])

"""A pretend Toka for the app's tests and pictures: somebody signed in, made-up people and chats.
What's public is read from the real site, so pictures and emojis are real too. Nothing is ever sent there."""
import json, os, sys, time, urllib.request
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SITE = "https://toka.serika.dev"
VIDEO = "https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4"
ago = lambda m: (datetime.now(timezone.utc) - timedelta(minutes=m)).strftime("%Y-%m-%dT%H:%M:%S.000Z")
oid = lambda n: f"{n:024x}"
ME = {"_id": oid(1), "name": "Mika", "username": "mika", "bio": "Photos, cats and too much tea", "isSelf": True, "isPremium": False, "termsAccepted": True, "email": "mika@example.test", "followersCount": 128, "followingCount": 42, "tweetsCount": 17, "createdAt": "2026-03-01T10:00:00.000Z"}
YUKI, REN = ({"_id": oid(i), "name": n, "username": n.lower()} for i, n in ((2, "Yuki"), (3, "Ren")))
cache = {}


def site(path):
    if path not in cache:
        with urllib.request.urlopen(urllib.request.Request(SITE + path, headers={"User-Agent": "TokaiOS/tests"}), timeout=15) as r:
            cache[path] = r.read()
    return cache[path]


def post(i, user, text, m, **more):
    return {"_id": oid(i), "kind": "tweet", "user": user, "content": text, "createdAt": ago(m), "likesCount": 0, "repliesCount": 0, "retweetsCount": 0, **more}


POSTS = [post(101, YUKI, "First snow of the year ❄️", 4, likesCount=12, repliesCount=2),
         post(102, REN, "watch this in the feed", 9, mediaFiles=[{"_id": oid(9), "url": VIDEO, "mimeType": "video/mp4"}]),
         post(103, YUKI, "Tea or coffee?", 20, poll={"options": ["Tea", "Coffee"], "voteCounts": [7, 3], "totalVotes": 10, "endsAt": ago(-600), "isExpired": False, "userVote": None}),
         post(104, REN, "This one still gets me https://youtu.be/dQw4w9WgXcQ", 31)]
CHAT = [{"id": f"m{i}", "authorId": a, "author": {"id": a, "username": a, "name": a.title()}, "content": t, "createdAt": ago(m)} for i, (a, t, m) in enumerate([("yuki", "Are you coming tonight?", 42), ("me", "Yes! Bringing the board games", 40), ("yuki", "Perfect", 39), ("yuki", "Don't forget the snacks 😄", 38), ("me", "On my way", 3)])]
TALK = {"kind": "dm", "id": "yuki", "channelId": "c1", "name": "Yuki", "members": [{"id": "yuki", "username": "yuki", "name": "Yuki", "tokaUsername": "yuki"}], "lastMessage": {"preview": "On my way", "authorId": "me", "createdAt": ago(3)}, "unread": 0}
MINE = [post(110, ME, "Trying the new app!", 30, likesCount=5), post(111, ME, "Look at this https://cdn.ado.wtf/gifs/cmkx5ippv0000x06cnq0v25zo/lQIbGFaQtz.gif", 50)]
REPLIES = {}
TALKS = [TALK]
# Somebody new, until there's an answer.
ASKS = [{"kind": "dm", "id": "ren", "channelId": "c2", "name": "Ren", "members": [{"id": "ren", "username": "ren", "name": "Ren", "tokaUsername": "ren"}], "lastMessage": {"preview": "Is this the right Mika?", "authorId": "ren", "createdAt": ago(9)}, "unread": 0, "request": True}]
PINNED = []
# An encrypted chat, with keys and a message made by SerikaCord's own code (tests/fixtures). The PIN is 482913.
with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "Tests", "serikacord-e2ee.json")) as f: FX = json.load(f)
K = FX["keys"]
NORA = {"id": FX["peer"], "username": "nora", "name": "Nora"}
SEALED = [{"id": "11111111-0000-4000-8000-000000000001", "channelId": FX["channel"], "authorId": FX["peer"], "author": NORA, "content": "", "encrypted": True, "envelope": FX["serikacordEnvelope"]["envelope"], "createdAt": ago(5)}]
SECRET_TALK = {"kind": "dm", "id": FX["peer"], "channelId": FX["channel"], "name": "Nora", "members": [NORA], "e2ee": True, "lastMessage": {"preview": "Encrypted message", "authorId": FX["peer"], "createdAt": ago(5)}, "unread": 0}
if "--store" not in sys.argv: TALKS.append(SECRET_TALK)
WRONG = []
pub = lambda d: {k: d[k] for k in ("id", "ecdhPub", "signPub", "sig")}
keys = lambda who, name: {"userId": who, "identityPub": K[name + "Identity"]["pub"], "backupPub": K[name + "Backup"]["pub"], "backupSig": K[name + "BackupSig"], "devices": [pub(K[name + "Device"])], "revokedDevices": [], "notifyKeys": []}
# Somebody with a private profile, and who asks to follow Mika.
KIRA = {"_id": oid(7), "name": "Kira", "username": "kira", "isPrivate": True}
ASKED = []
WAITING = [{**REN, "bio": "Trains"}]
NOTES = [("org_invite", {"_id": oid(9), "name": "Serika Games", "username": "games", "isVerified": True, "verifiedAs": "brand"}, None, 1, False), ("reply", YUKI, "Can I come too?", 3, False), ("like", REN, "First snow of the year", 8, False), ("follow", REN, None, 60, True), ("mention", YUKI, "hey @mika look at this", 95, True)]

if "--store" in sys.argv:
    from store import *  # noqa: F403
    POSTS = POSTS + [ASK]  # noqa: F405

LEGAL = {"version": "2026-12-29", "changes": ["The terms and the privacy policy are written out in much more detail.", "The privacy policy lists what we store, why, for how long, and who else handles it."]}
CONFIRMED = []
ORG = {"name": "Serika Games", "username": "games"}
JOINED = []
games = lambda: {"_id": oid(9), "name": "Serika Games", "username": "games", "bio": "We make small games", "isVerified": True, "verifiedAs": "brand", "createdAt": ago(90000), "membersCount": 1 + len(JOINED), **({"isMember": True} if JOINED else {"orgInvite": True})}


# One that's always there, to check what is sent for it.
LAB = {"id": "00000000-0000-4000-8000-0000000000aa", "name": "labwave", "url": "http://localhost:3177/none.png"}
TOPIC = {"topic": "The last cookie is missing", "line": "Three people deny everything, and one of them has crumbs on their keyboard.", "category": "Food"}
def trends():
    face = lambda u: {k: u[k] for k in ("username", "name", "avatar") if u.get(k)}
    return {"trending": [
        {"hashtag": TOPIC["topic"], "count": 14, "line": TOPIC["line"], "category": "Food", "people": 9, "faces": [face(YUKI), face(REN), face(ME)], "picture": "https://upload.wikimedia.org/wikipedia/commons/thumb/f/f1/2ChocolateChipCookies.jpg/960px-2ChocolateChipCookies.jpg", "isNew": True},
        {"hashtag": "Everybody is a cat person today", "count": 8, "line": "It started with one sleepy picture and now nobody can stop.", "category": "Animals", "people": 6, "faces": [face(REN), face(YUKI)]},
        {"hashtag": "Season 4 ate everyone's weekend", "count": 1200, "line": "Sleep is cancelled, says a person who has been awake since Friday.", "category": "Gaming", "people": 310, "faces": [face(ME)], "isNew": True},
        {"hashtag": "#place", "count": 2, "people": 2}]}


def emojis():
    found = {e["id"]: e for p in json.loads(site("/api/tweets?limit=50"))["items"] for e in p.get("customEmojis") or []}
    return {"groups": [{"id": "g", "name": "Serika", "emojis": [LAB] + list(found.values())}]}


class Toka(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass

    def say(self, body, status=200, kind="application/json"):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def live(self):
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Connection", "close")
        self.end_headers()
        try:
            self.wfile.write(b'data: {"type":"connected"}\n\n')
            while True:
                self.wfile.flush()
                time.sleep(5)
                self.wfile.write(b": still here\n\n")
        except OSError:
            pass
        self.close_connection = True

    def do_GET(self):
        path, _, query = self.path.partition("?")
        if path.endswith("/stream") or path == "/api/live": return self.live()
        if path.startswith("/store/"):
            with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "store", os.path.basename(path)), "rb") as f: return self.say(f.read(), kind="image/jpeg")
        if path == "/api/config": return self.say({"accountsUrl": "https://accounts.serika.dev", "assistant": True})
        # -session legal: someone who still has to confirm new terms.
        if path == "/api/profile": return self.say({"user": {**ME, "legalUpdate": LEGAL} if "toka_session=legal" in (self.headers.get("Cookie") or "") and not CONFIRMED else ME})
        if path == "/api/users/kira": return self.say({"user": {**KIRA, "bio": "Sketches", "createdAt": ago(90000), "closed": True, "followsHidden": True, "requested": bool(ASKED)}})
        if path.startswith("/api/users/kira/"): return self.say({"items": [], "nextCursor": None, "private": True})
        if path == "/api/profile/follow-requests": return self.say({"items": WAITING, "nextCursor": None, "total": len(WAITING)})
        if path == "/api/e2ee/status": return self.say({"enabled": True, "identity": {"identityPub": K["meIdentity"]["pub"], "backupPub": K["meBackup"]["pub"], "hasBackup": True}, "device": None, "pin": {"available": True, "set": True, "attemptsLeft": 10 - len(WRONG), "lockedAt": None}})
        if path == "/api/e2ee/pin": return self.say({"salt": FX["pinKat"]["salt"], "iterations": FX["pinKat"]["iterations"], "identityPub": K["meIdentity"]["pub"]})
        if path.startswith("/api/e2ee/channels/"): return self.say({"channelId": FX["channel"], "e2ee": True, "version": "1", "members": [keys(FX["me"], "me"), keys(FX["peer"], "peer")]})
        if path == f"/api/messages/dm/{FX['peer']}": return self.say({"me": FX["me"], "channelId": FX["channel"], "e2ee": True, "messages": SEALED, "conversation": SECRET_TALK})
        if path == "/api/users/mika": return self.say({"user": {**ME, "org": ORG} if JOINED else ME})
        if path == "/api/users/games": return self.say({"user": games()})
        if path == "/api/users/games/members": return self.say({"items": [{**YUKI, "bio": "", "org": ORG}], "nextCursor": None})
        if path == "/api/users/games/tweets": return self.say({"items": [], "nextCursor": None})
        if path in ("/api/users/mika/followers", "/api/users/mika/following"): return self.say({"items": [{**u, "bio": "", "isFollowing": u is YUKI, "followsYou": True} for u in (YUKI, REN)][: 2 if path.endswith("ers") else 1], "nextCursor": None})
        if path == "/api/users/mika/tweets": return self.say({"items": sorted(({**p, "pinned": p["_id"] in PINNED} for p in MINE), key=lambda p: not p["pinned"]), "nextCursor": None})
        if path in ("/api/users/mika/replies", "/api/users/mika/media", "/api/users/mika/likes"): return self.say({"items": [post(150, YUKI, "Something I liked", 90)] if path.endswith("likes") else [], "nextCursor": None})
        if path == "/api/profile/email-settings": return self.say({"emailNotifications": {"enabled": True, "replies": True, "mentions": True}})
        if path == "/api/trending": return self.say(trends())
        if path == "/api/search" and "cookie" in query: return self.say({"items": [post(410, REN, "okay who ate it", 5), post(411, YUKI, "Not me. Those are other crumbs.", 4)], "users": [], "trend": TOPIC})
        if path == "/api/emojis": return self.say(emojis())
        if path == "/api/messages": return self.say({"me": "me", "conversations": TALKS, "requests": ASKS})
        if path == "/api/messages/unread": return self.say({"count": 1})
        if path == "/api/messages/dm/ren": return self.say({"me": "me", "channelId": "c2", "messages": [{"id": "r1", "authorId": "ren", "author": {"id": "ren", "username": "ren", "name": "Ren"}, "content": "Is this the right Mika?", "createdAt": ago(9)}], "conversation": next(t for t in TALKS + ASKS if t["id"] == "ren")})
        if path == "/api/messages/dm/yuki": return self.say({"me": "me", "channelId": "c1", "messages": CHAT, "conversation": next(t for t in TALKS if t["id"] == "yuki")})
        if path == "/api/notifications":
            if "countOnly" in query: return self.say({"unreadCount": 2})
            return self.say({"items": [{"_id": oid(200 + i), "type": t, "fromUser": u, "excerpt": e, "createdAt": ago(m), "read": r, "href": "/@games" if t == "org_invite" else f"/tweet/{oid(101)}"} for i, (t, u, e, m, r) in enumerate(NOTES)], "unreadCount": 2})
        if path == "/api/tweets": return self.say({"items": POSTS[:4] if "--store" in sys.argv else POSTS + (json.loads(site("/api/tweets?limit=10"))["items"] if "cursor" not in query else []), "nextCursor": None})
        for p in POSTS:
            if path == f"/api/tweets/{p['_id']}": return self.say({"tweet": p})
            if path == f"/api/tweets/{p['_id']}/replies": return self.say({"items": REPLIES[p["_id"]] if p["_id"] in REPLIES else [{**post(300, REN, "So pretty!", 2), "kind": "reply", "tweetId": p["_id"], "replyingTo": YUKI}], "nextCursor": None})
        try: self.say(site(self.path))
        except Exception as e: self.say({"error": str(e)}, 404)

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}")
        if self.path == "/api/tweets" and ME["email"] in body["content"] and body.get("askPrivate") and not body.get("confirmed"): return self.say({"error": "This contains your email address, and everyone can see it once it’s posted.", "code": "PRIVATE_INFO"}, 409)
        if self.path == "/api/tweets" and "labwave" in body["content"] and body["content"] != "look <:labwave:%s> here" % LAB["id"]: return self.say({"error": "Not sent as an emoji: " + body["content"]}, 400)
        if self.path == "/api/tweets": return self.say({"tweet": post(400, ME, body["content"], 0, **({"replyAudience": body["replyAudience"]} if body.get("replyAudience", "everyone") != "everyone" else {}))}, 201)
        if self.path == "/api/messages/requests/c2":
            if body["action"] == "accept": TALKS.append({k: v for k, v in ASKS[0].items() if k != "request"})
            ASKS.clear()
            return self.say({"ok": True})
        if self.path.endswith("/pin"):
            PINNED[:] = [self.path.split("/")[3]] if body["active"] else []
            return self.say({"pinned": body["active"]})
        if self.path == "/api/profile/privacy":
            ME.update(body)
            if body.get("isPrivate"): ME["followRequests"] = len(WAITING)
            return self.say(body)
        if self.path == "/api/users/kira/follow":
            ASKED[:] = [True] if body["active"] else []
            return self.say({"isFollowing": False, "requested": bool(ASKED), "followersCount": 0})
        if self.path == "/api/users/ren/request":
            WAITING.clear()
            ME["followRequests"] = 0
            return self.say({"done": True, "followRequests": 0})
        if self.path == "/api/e2ee/pin/unlock":
            if body["verifier"] == FX["pinKat"]["verifier"]: return self.say({k: FX["pinBundle"][k] for k in ("secret", "bundle", "identityPub")})
            WRONG.append(True)
            return self.say({"error": "Wrong PIN", "code": "e2ee_pin_wrong", "attemptsLeft": 10 - len(WRONG)}, 403)
        if self.path == f"/api/messages/dm/{FX['peer']}":
            # Nothing readable may ever arrive here.
            if "content" in body or not body.get("e2ee"): return self.say({"error": "This went out in the open"}, 400)
            SEALED.append({"id": f"11111111-0000-4000-8000-{len(SEALED) + 1:012d}", "channelId": FX["channel"], "authorId": FX["me"], "content": "", "encrypted": True, "envelope": body["e2ee"], "createdAt": ago(0)})
            return self.say({"message": SEALED[-1]})
        if self.path == "/api/users/games/membership":
            JOINED[:] = [True] if body["action"] == "accept" else []
            return self.say({"user": games()})
        if self.path == "/api/profile/terms":
            if body.get("version") != LEGAL["version"]: return self.say({"error": "Which version?"}, 400)
            CONFIRMED.append(True)
        if self.path == "/api/messages/dm/yuki": return self.say({"message": {"id": f"m{time.time()}", "authorId": "me", "content": body["content"], "createdAt": ago(0)}})
        self.say({"ok": True})

    do_PUT = do_PATCH = do_DELETE = do_POST


ThreadingHTTPServer.daemon_threads = True
ThreadingHTTPServer(("127.0.0.1", 3177), Toka).serve_forever()

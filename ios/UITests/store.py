"""Made-up people and posts for the App Store pictures (python3 mock.py --store).
The photos are CC0, see README.md."""
from datetime import datetime, timedelta, timezone

ago = lambda m: (datetime.now(timezone.utc) - timedelta(minutes=m)).strftime("%Y-%m-%dT%H:%M:%S.000Z")
oid = lambda n: f"{n:024x}"
pic = lambda n: f"http://localhost:3177/store/{n}.jpg"
who = lambda i, name, image, **more: {"_id": oid(i), "name": name, "username": name.replace(" ", "").lower(), "avatar": pic(image), **more}

ME = {**who(1, "Mika", "cat"), "bio": "Photos, trains and far too much tea. Say hi! 🍵", "banner": pic("banner"), "isVerified": True, "isSelf": True, "isPremium": False, "termsAccepted": True,
      "email": "mika@example.test", "followersCount": 1284, "followingCount": 203, "tweetsCount": 86, "createdAt": "2025-03-04T10:00:00.000Z"}
YUKI, REN, SORA, NAO, HANA, KAI = who(2, "Yuki", "moon"), who(3, "Ren", "sea"), who(4, "Sora", "leaf"), who(5, "Nao", "nao"), who(6, "Hana", "hana"), who(7, "Kai", "kai")
GAMES = {**who(8, "Serika Games", "games", isVerified=True, verifiedAs="brand"), "username": "SerikaGames"}
SERIKA = who(9, "Serika", "serika", isVerified=True, verifiedAs="brand", isAssistant=True)
MIKA = {k: ME[k] for k in ("_id", "name", "username", "avatar", "isVerified")}


def post(i, user, text, m, likes=0, replies=0, reposts=0, **more):
    return {"_id": oid(i), "kind": "tweet", "user": user, "content": text, "createdAt": ago(m), "likesCount": likes, "repliesCount": replies, "retweetsCount": reposts, **more}


FOX = [{"_id": oid(90), "url": pic("snow"), "mimeType": "image/jpeg"}]
POSTS = [post(101, YUKI, "First snow of the year, and this one already gave up on today ❄️", 3, 128, 9, 14, mediaFiles=FOX),
         post(102, GAMES, "The new board is open. **One pixel each**, all night long. #place", 12, 342, 27, 51),
         post(103, REN, "👋🐸", 20, 36, 2),
         post(104, SORA, "Settle this for us", 31, 18, 6, poll={"options": ["Window seat", "Aisle seat"], "voteCounts": [71, 24], "totalVotes": 95, "endsAt": ago(-600), "isExpired": False, "userVote": 0})]
ASK = post(105, MIKA, "@serika eggs, rice and half an onion. What do I cook tonight?", 2, 6, 1)
MINE = [post(106, MIKA, "Two hours on the cliffs for one minute of this light. Worth it.", 60, 87, 11, 6), post(107, MIKA, "Night train, window seat, headphones on. That's the post.", 300, 154, 7, 19), post(108, MIKA, "Tea number four. No regrets.", 900, 61, 8, 2)]
REPLIES = {ASK["_id"]: [{**post(301, SERIKA, "Omurice! Fry the onion until it's soft, stir in the rice with a little ketchup, then fold it into a thin omelette. One pan, 15 minutes. If you have cheese, now is its moment 🍳", 1, 12), "kind": "reply", "tweetId": ASK["_id"], "replyingTo": MIKA}]}


def talk(u, preview, m, mine=False, unread=0):
    n = u["username"].lower()
    return {"kind": "dm", "id": n, "channelId": f"c-{n}", "name": u["name"], "avatar": u["avatar"], "members": [{"id": n, "username": n, "name": u["name"], "avatar": u["avatar"], "tokaUsername": u["username"]}],
            "lastMessage": {"preview": preview, "authorId": "me" if mine else n, "createdAt": ago(m)}, "unread": unread}


TALKS = [talk(NAO, "Omw! Save me a seat", 0), talk(YUKI, "did you see the snow outside??", 4, unread=2), talk(REN, "train at 9:10, don't be late", 38), talk(SORA, "sent you the recipe", 60, mine=True),
         talk(GAMES, "Your clan placed 412 pixels today", 180), talk(HANA, "haha yes, same time tomorrow", 900), talk(KAI, "ok ok I'll try it", 1500)]
CHAT = [{"id": f"m{i}", "authorId": a, "author": {"id": a, "username": a, "name": a.title()}, "content": t, "createdAt": ago(m)} for i, (a, t, m) in enumerate([
    ("yuki", "are you up yet", 12), ("me", "Barely ☕", 11), ("yuki", "did you see the snow outside??", 4), ("yuki", "there's a FOX in it", 4)])]
NOTES = [("like", YUKI, "Two hours on the cliffs", 2, False), ("follow", REN, None, 6, False), ("retweet", GAMES, "Night train, window seat", 15, True), ("mention", SORA, "ask @mika, they know trains", 40, True)]

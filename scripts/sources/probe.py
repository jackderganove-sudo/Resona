#!/usr/bin/env python3
"""Runde 17: probe Mixcloud + SoundCloud from CI (stdlib only). Prints shortened
responses so fixtures can be built and shows whether plain HTTP (no browser TLS
impersonation) is enough. No audio is downloaded; stream URLs are only HEAD-checked."""
import base64, itertools, json, re, sys, urllib.parse, urllib.request

UA = "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0 Mobile Safari/537.36"

def get(url, headers=None, method="GET"):
    req = urllib.request.Request(url, headers={"User-Agent": UA, **(headers or {})}, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, dict(r.headers), r.read() if method == "GET" else b""
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()

def show(name, status, body, n=6000):
    print(f"\n===== {name}: HTTP {status} =====")
    print(body[:n].decode("utf-8", "replace") if isinstance(body, bytes) else str(body)[:n])

KEY = "IFYOUWANTTHEARTISTSTOGETPAIDDONOTDOWNLOADFROMMIXCLOUD"
def xor(s):
    return "".join(chr(c ^ ord(k)) for c, k in zip(base64.b64decode(s), itertools.cycle(KEY)))

def mixcloud():
    for path in ["search/?q=boiler+room&type=cloudcast&limit=2", "search/?q=boiler&type=user&limit=1", "search/?q=techno&type=tag&limit=2", "discover/house/latest/?limit=1",
                 "discover/house/popular/?limit=2", "spartacus/?metadata=1",
                 "spartacus/cloudcasts/?limit=2", "spartacus/party-time/"]:
        s, h, b = get("https://api.mixcloud.com/" + path)
        show("mixcloud api " + path, s, b, 20000)
        print("rate headers:", {k: v for k, v in h.items() if "rate" in k.lower() or "retry" in k.lower()})
    q = """{
  cloudcastLookup(lookup: {username: "spartacus", slug: "party-time"}) {
    id name slug url audioLength description isExclusive restrictedReason plays publishDate
    owner { displayName username url }
    picture(width: 1024, height: 1024) { url }
    tags { tag { name } }
    streamInfo { url hlsUrl dashUrl }
    sections {
      __typename
      ... on TrackSection { artistName songName startSeconds }
      ... on ChapterSection { chapter startSeconds }
    }
  }
}"""
    s, h, b = get("https://app.mixcloud.com/graphql?" + urllib.parse.urlencode({"query": q}))
    show("mixcloud graphql (plain)", s, b, 4000)
    try:
        si = json.loads(b)["data"]["cloudcastLookup"]["streamInfo"]
        for k, v in si.items():
            if v:
                u = xor(v)
                print(k, "->", re.sub(r"\?.*", "?…", u))
                hs, hh, _ = get(u, method="HEAD")
                print("   HEAD", hs, hh.get("Content-Type"), hh.get("Content-Length"))
    except Exception as e:
        print("decode failed:", e)

def soundcloud():
    s, h, b = get("https://soundcloud.com/")
    print("\nsoundcloud.com", s)
    m = re.search(rb'"clientId"\s*:\s*"([0-9a-zA-Z]{32})"', b)
    cid = m.group(1).decode() if m else None
    print("client_id in html:", bool(cid))
    for src in reversed(re.findall(rb'<script[^>]+src="([^"]+)"', b)):
        s2, _, js = get(src.decode())
        m = re.search(rb'client_id\s*:\s*"([0-9a-zA-Z]{32})"', js)
        if m and not cid:
            cid = m.group(1).decode(); break
    print("client_id found:", bool(cid))
    if not cid:
        srcs = re.findall(rb'<script[^>]+src="([^"]+)"', b)
        print("script srcs:", [x.decode()[:90] for x in srcs])
        for m in re.finditer(rb'client_?[iI]d[^\n]{0,40}', b):
            print("html hit:", m.group(0)[:80])
        for src in srcs:
            _, _, js = get(src.decode())
            for m in re.finditer(rb'.{0,30}client_?[iI]d.{0,50}', js):
                print("js hit", src.decode()[-40:], m.group(0)[:100])
    if not cid:
        return
    api = "https://api-v2.soundcloud.com/"
    for path in ["search/tracks?q=daft+punk&limit=2", "search/users?q=odesza&limit=1",
                 "search/playlists?q=lofi&limit=1",
                 "resolve?url=" + urllib.parse.quote("https://soundcloud.com/forss/flickermood")]:
        sep = "&" if "?" in path else "?"
        s, h, b = get(api + path + sep + "client_id=" + cid)
        show("soundcloud " + path, s, b, 5000)
        if path.startswith("resolve") and s == 200:
            t = json.loads(b)
            for tr in t.get("media", {}).get("transcodings", []):
                s3, _, b3 = get(tr["url"] + "?client_id=" + cid + ("&track_authorization=" + t["track_authorization"] if t.get("track_authorization") else ""))
                print(tr.get("preset"), tr.get("format"), tr.get("snipped"), "->", s3, b3[:120])
            s4, _, b4 = get(api + f"tracks/{t['id']}/related?limit=2&client_id=" + cid)
            show("soundcloud related", s4, b4, 2000)

if __name__ == "__main__":
    (mixcloud if "mixcloud" in sys.argv else soundcloud if "soundcloud" in sys.argv else lambda: (mixcloud(), soundcloud()))()

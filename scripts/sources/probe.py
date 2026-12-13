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

# Daily check: the job fails when extraction breaks (Mixcloud stream, SoundCloud client_id/stream).
FAILURES = []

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
                if k == "url" and hs != 200:
                    FAILURES.append(f"mixcloud: progressive stream HEAD {hs}")
        if not si.get("url"):
            FAILURES.append("mixcloud: no progressive stream url")
    except Exception as e:
        print("decode failed:", e)
        FAILURES.append(f"mixcloud: graphql/decode failed ({e})")


def dump(name, status, body):
    """Full response between markers, for building test fixtures from the job log."""
    print(f"\n<<<FIXTURE {name} HTTP {status}>>>")
    try:
        print(json.dumps(json.loads(body), separators=(",", ":"))[:60000])
    except Exception:
        print(body[:2000])
    print(f"<<<END {name}>>>")

def soundcloud_fixtures(cid):
    api = "https://api-v2.soundcloud.com/"
    def q(path):
        sep = "&" if "?" in path else "?"
        return get(api + path + sep + "client_id=" + cid)
    s, _, b = q("search/tracks?q=forss&limit=3"); dump("sc_search_tracks", s, b)
    s, _, b = q("search/users?q=forss&limit=2"); dump("sc_search_users", s, b)
    s, _, b = q("search/playlists?q=lofi&limit=2"); dump("sc_search_playlists", s, b)
    s, _, b = q("search/albums?q=lofi&limit=2"); dump("sc_search_albums", s, b)
    s, _, b = q("resolve?url=" + urllib.parse.quote("https://soundcloud.com/forss/flickermood")); dump("sc_track", s, b)
    track = json.loads(b) if s == 200 else {}
    if track:
        s, _, b = q(f"tracks/{track['id']}/related?limit=3"); dump("sc_related", s, b)
        uid = track["user"]["id"]
        s, _, b = q(f"users/{uid}"); dump("sc_user", s, b)
        s, _, b = q(f"users/{uid}/tracks?limit=3"); dump("sc_user_tracks", s, b)
        ok = False
        for tr in track.get("media", {}).get("transcodings", [])[:2]:
            s, _, b = get(tr["url"] + "?client_id=" + cid + "&track_authorization=" + track.get("track_authorization", ""))
            dump("sc_stream_" + tr.get("preset", "x"), s, b)
            ok = ok or (s == 200 and b'"url"' in b)
        if not ok:
            FAILURES.append("soundcloud: no stream url for the test track")
    else:
        FAILURES.append("soundcloud: test track not resolvable")
    s, _, b = q("resolve?url=" + urllib.parse.quote("https://soundcloud.com/forss/sets/soulhack")); dump("sc_playlist", s, b)
    # Go+ preview (snipped) and a downloadable track.
    for term in ["the weeknd blinding lights", "dua lipa levitating"]:
        s, _, b = q("search/tracks?q=" + urllib.parse.quote(term) + "&limit=10")
        if s != 200: continue
        for t in json.loads(b).get("collection", []):
            if t.get("policy") == "SNIP" or any(x.get("snipped") for x in t.get("media", {}).get("transcodings", [])):
                dump("sc_track_snipped", 200, json.dumps(t).encode()); break
        else:
            continue
        break
    s, _, b = q("search/tracks?q=free+download&limit=20")
    if s == 200:
        for t in json.loads(b).get("collection", []):
            if t.get("downloadable") and t.get("has_downloads_left"):
                dump("sc_track_downloadable", 200, json.dumps(t).encode())
                s2, _, b2 = q(f"tracks/{t['id']}/download")
                print("download endpoint:", s2, list(json.loads(b2).keys()) if s2 == 200 else b2[:200])
                break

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
        FAILURES.append("soundcloud: client_id not found")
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
    soundcloud_fixtures(cid)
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
    print("\n===== RESULT =====")
    for f in FAILURES:
        print("FAIL", f)
    if FAILURES:
        sys.exit(1)
    print("extraction OK (Mixcloud + SoundCloud)")

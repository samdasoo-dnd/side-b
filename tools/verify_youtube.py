#!/usr/bin/env python3
"""YouTube.kt 의 InnerTube 로직을 그대로 파이썬으로 옮겨 실제 응답을 확인하는 검증 스크립트."""
import json
import sys
import urllib.request

UA_VR = ("com.google.android.apps.youtube.vr.oculus/1.65.10 "
         "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip")
UA_WEB = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
          "Chrome/131.0.0.0 Safari/537.36")
WEB_VERSION = "2.20260101.00.00"


def post(url, body, headers):
    data = json.dumps(body).encode()
    req = urllib.request.Request(url, data=data, headers=headers, method="POST")
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read().decode())


visitor = {"v": ""}


def refresh_visitor():
    body = {"context": {"client": {"clientName": "ANDROID_VR", "clientVersion": "1.65.10"}}}
    out = post("https://youtubei.googleapis.com/youtubei/v1/visitor_id?prettyPrint=false", body, {
        "Content-Type": "application/json", "User-Agent": UA_VR})
    token = out.get("responseContext", {}).get("visitorData", "")
    if token:
        visitor["v"] = token
    return token


def search(q):
    body = {
        "context": {"client": {"clientName": "WEB", "clientVersion": WEB_VERSION, "hl": "ko", "gl": "KR"}},
        "query": q,
        "params": "EgIQAQ%3D%3D",
    }
    out = post("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", body, {
        "Content-Type": "application/json", "User-Agent": UA_WEB,
        "X-YouTube-Client-Name": "1", "X-YouTube-Client-Version": WEB_VERSION,
        "Origin": "https://www.youtube.com", "Referer": "https://www.youtube.com/"})

    found = []

    def walk(node):
        if isinstance(node, dict):
            for key in ("videoRenderer", "compactVideoRenderer", "videoWithContextRenderer"):
                if key in node:
                    r = node[key]
                    title = ""
                    runs = r.get("title", {}).get("runs")
                    if runs:
                        title = "".join(x.get("text", "") for x in runs)
                    owner = ""
                    o = r.get("ownerText", {}).get("runs")
                    if o:
                        owner = "".join(x.get("text", "") for x in o)
                    found.append((r.get("videoId", ""), title, owner,
                                  r.get("lengthText", {}).get("simpleText", "")))
            for v in node.values():
                walk(v)
        elif isinstance(node, list):
            for v in node:
                walk(v)

    walk(out)
    return found


def player(video_id, client="ANDROID_VR"):
    if client == "ANDROID_VR":
        if not visitor["v"]:
            refresh_visitor()
        c = {"clientName": "ANDROID_VR", "clientVersion": "1.65.10", "hl": "ko", "gl": "KR",
             "deviceMake": "Oculus", "deviceModel": "Quest 3", "osName": "Android",
             "osVersion": "12L", "androidSdkVersion": 32}
        if visitor["v"]:
            c["visitorData"] = visitor["v"]
        ua, name_id = UA_VR, "28"
    else:
        c = {"clientName": "IOS", "clientVersion": "20.10.3", "hl": "ko", "gl": "KR",
             "deviceMake": "Apple", "deviceModel": "iPhone16,2", "osName": "iPhone", "osVersion": "18.3.2.22D82"}
        ua = "com.google.ios.youtube/20.10.3 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        name_id = "5"

    body = {"context": {"client": c}, "videoId": video_id, "contentCheckOk": True, "racyCheckOk": True}
    out = post("https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false", body, {
        "Content-Type": "application/json", "User-Agent": ua,
        "X-YouTube-Client-Name": name_id, "X-YouTube-Client-Version": c["clientVersion"],
        "Origin": "https://www.youtube.com"})

    status = out.get("playabilityStatus", {})
    if status.get("status") != "OK":
        return {"client": client, "status": status.get("status"), "reason": status.get("reason")}

    adaptive = out.get("streamingData", {}).get("adaptiveFormats", [])
    audio = [(f.get("itag"), f.get("mimeType"), f.get("url", "")[:80], len(f.get("url", "")))
             for f in adaptive if str(f.get("mimeType", "")).startswith("audio/")]
    return {
        "client": client,
        "status": "OK",
        "title": out.get("videoDetails", {}).get("title"),
        "audio_formats": audio,
        "expires": out.get("streamingData", {}).get("expiresInSeconds"),
    }


if __name__ == "__main__":
    print("== visitor_id ==", (refresh_visitor() or "none")[:24])

    print("\n== search: 아이유 밤편지 ==")
    results = search("아이유 밤편지")
    print(f"{len(results)} results")
    for r in results[:5]:
        print("  ", r)

    vid = results[0][0] if results else "dQw4w9WgXcQ"
    print(f"\n== player(ANDROID_VR) {vid} ==")
    print(json.dumps(player(vid), ensure_ascii=False)[:700])

    print(f"\n== player(IOS) {vid} ==")
    print(json.dumps(player(vid, "IOS"), ensure_ascii=False)[:500])

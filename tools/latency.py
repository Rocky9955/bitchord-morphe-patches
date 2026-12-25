#!/usr/bin/env python3
"""How long songs took until they played, and until they played in lossless.

latency.py LOG...   each LOG is the text of "Copy log" in BitChord's player for one song (or a folder
                    of such files). Copy it 10 to 15 seconds after the song started.

Use archived songs only: the others can never get there.

Exits with 1 if the medians are worse than v2.5 allows. The connection varies, so compare builds on the
same phone, on the same connection and by turns before blaming the code.
"""
import re
import statistics
import sys
from pathlib import Path

HOW = {"1": "previous song ended", "2": "next", "3": "tapped"}  # why BitChord changed the song
# Seconds until lossless: the median must stay under this. v2.5 had 0.15 and 0.94, v2.4 1.45 and 1.83.
LIMIT = {"next": 0.3, "tapped": 1.2}
FROM_START = 0.8  # and so many "next" songs must be lossless from their first sound; v2.5 had 92%


def seconds(clock):
    h, m, s = clock.split(":")
    return int(h) * 3600 + int(m) * 60 + float(s)


def read(text):
    song = re.search(r"^id=(\S+)", text, re.M)
    lines = [(seconds(t), x) for t, x in re.findall(r"^(\d\d:\d\d:\d\d\.\d{3}) [A-Z] (.*)$", text, re.M)]
    if not song or not lines:
        return None
    song = re.escape(song[1])

    def first(pattern, after=0.0):
        return next(((t, m) for t, x in lines if t >= after and (m := re.search(pattern, x))), None)

    chosen = first(rf"track selected: {song} \(reason=(\d)\)")
    if not chosen:
        return None
    began, how = chosen
    sound = first(r"first audio: (\d+)ms", began)
    kind = first(rf"{song} <- audio/(\w+)", began - 0.5)
    better = first(r"upgraded to (FLAC|ALAC|MP4).* at (\d+)ms \(Unofficial Telegram\)", began)
    # BitChord leaves "first audio" out for some songs; the format line comes at almost the same time.
    heard = int(sound[1][1]) / 1000 if sound else kind[0] - began if kind else None
    at_once = bool(kind and kind[1][1] in ("flac", "alac"))
    return {
        "title": text.split("\n")[0].replace("BitChord log — ", "")[:46],
        "how": HOW.get(how[1], "reason " + how[1]),
        "sound": heard,
        "lossless": heard if at_once else better[0] - began if better else None,
        "at_once": at_once,
        "held": bool(first(r"was waited for \d+ms", began - 1.5)),
    }


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    files = [f for a in sys.argv[1:] for f in (sorted(Path(a).glob("*.txt")) if Path(a).is_dir() else [Path(a)])]
    songs = [s for f in files if (s := read(f.read_text("utf-8")))]
    if not songs:
        sys.exit(__doc__)
    show = lambda v: "     -" if v is None else f"{v:5.2f}s"
    for s in songs:
        print(f"{s['title']:46} {s['how']:19} sound {show(s['sound'])}  lossless {show(s['lossless'])}"
              f"{'  from the first sound' if s['at_once'] else ''}")
    bad = False
    for how, limit in LIMIT.items():
        group = [s for s in songs if s["how"] == how]
        if not group:
            continue
        # A song that never got lossless counts as endless, not as missing.
        median = statistics.median(s["lossless"] if s["lossless"] is not None else 99.0 for s in group)
        share = sum(s["at_once"] for s in group) / len(group)
        ok = median <= limit and (how != "next" or share >= FROM_START)
        bad |= not ok
        print(f"\n{how}: {len(group)} songs, lossless after {median:.2f}s (limit {limit}s), "
              f"{share:.0%} from the first sound: {'ok' if ok else 'TOO SLOW'}"
              f"{'  (too few songs to tell, use 10 or more)' if len(group) < 10 else ''}")
        if how == "next" and not any(s["held"] for s in group):
            print("No song was waited for: the hold() hook is missing or never gets the current song.")
    sys.exit(1 if bad else 0)


main()

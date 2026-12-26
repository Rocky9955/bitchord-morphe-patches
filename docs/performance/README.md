# Where BitChord spends its time

BitChord 1.12 with the patches on one phone, 15 seconds of music with the player open, December 2026.

![BitChord playing music](bitchord-playing.svg)

Two thirds of the time goes into drawing the screen (green), which is BitChord's own work. The patches hardly show up. So
songs were not slow to start because of the processor, but because of the order in which BitChord asks its
sources. That is what v2.5 changed:

| Median time until a song plays in lossless | v2.4 | v2.5 and v2.6 |
| --- | --- | --- |
| Next song in the queue | 1.45 s | 0.15 s |
| Song tapped in the search | 1.83 s | 0.94 s |

[instructions.md](../../instructions.md#the-fast-start) explains how it works.

In the flamegraph, wider means more time, and what is below was called by what is above. [flamegraph.html](flamegraph.html)
has it to zoom into: download it and open it in a browser. It was recorded with simpleperf.

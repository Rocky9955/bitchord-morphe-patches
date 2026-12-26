# Fix the BitChord patches for a new BitChord version

For AI agents. Your job: make the patches work on a BitChord version they fail on, and keep everything
they do now, above all the **fast start**: archived songs play in lossless almost at once.

Repository: <https://github.com/Rocky9955/bitchord-morphe-patches>. All paths here start at its root.

Written on 26 December 2026 for patches v2.7 and BitChord 1.12, the newest at that time. Nothing here has been
tried on a newer BitChord, because there was none.

## Done means

All of these, on the new version **and** on 1.12:

1. `patch` ends without a failed patch, and every line that says "skipped" or "has no" is explained.
2. The hook list has every line of the reference list, or you can say what replaces a missing one.
3. `tools/check_on_phone.py` reports 0 problems, `tools/title_test.py` 0 wrong, and `tools/playlist_test.py` 13 checks ok.
4. The log of the patch says `Songs next in line wait for their Telegram copy`.
5. `tools/latency.py` says `ok` for "next" and "tapped", with 10 or more archived songs each, on a real phone.
6. The owner's Telegram login survived the update.

If you can't check one (no phone, say), tell the owner which one is open. Don't call the fix finished.

## Steps

You need JDK 21, Python 3, `adb`, and the jars listed at the top of `telegram-fixes/build.py`. Below,
`morphe.jar` is `morphe-desktop-*-all.jar`.

### 1. Find out what fails

Get `BitChord-vX_arm64-v8a.apk` from the [BitChord releases](https://github.com/TeamBitChord/BitChord/releases)
(not `BitChordTV`) and the latest `.mpp`. Patch the new version twice, and 1.12 once for comparison. Each run
takes half a minute.

Universal patches, made for unknown versions:

```bash
java -jar morphe.jar patch --patches patches.mpp --force --continue-on-error --exclusive \
  -e "Unofficial Telegram music (Universal / Future versions)" \
  -e "Copy song info on long press (Universal / Future versions)" \
  -e "Install as Bitchord+" -o universal.apk BitChord-new.apk
```

Regular patches, made for listed versions:

```bash
java -jar morphe.jar patch --patches patches.mpp --force --continue-on-error -o regular.apk BitChord-new.apk
```

Then list the hooks that made it into the app and compare them with 1.12:

```bash
java -cp morphe.jar tools/HookList.java universal.apk | diff tools/hooks-1.12-universal.txt -
```

(`tools/hooks-1.12-regular.txt` is for the regular ones.) Names like `ExternalSyntheticLambda10` or
`QrCodeKt` change in every BitChord release, because the compiler merges classes. A hook is lost only if its
right-hand side is gone.

Done when you have the exact list of lost hooks and the message for each.

### 2. Choose the smallest fix

| What you see | What to do |
| --- | --- |
| Nothing failed, only the version isn't listed | Add the version, see [Known gaps](#known-gaps) |
| Universal works, regular fails | Normal. The regular patch checks exact register counts (`onTrackBecameCurrent` must have 59, `onIsPlayingChanged` 12), so it breaks when nothing important changed. Leave it for the old versions and let the new one use the universal patch |
| `skipped "..."` | One hook lost its place. Find the new place, see [Where the patches touch BitChord](#where-the-patches-touch-bitchord) |
| `Songs next in line start as BitChord does it` | The fast start lost its most important hook. Fix `PlaybackHooks.java` |
| No line about "Songs next in line" at all | `EditPatch.java` no longer reaches one of the two patches. It has to add the call to the regular **and** the universal one |
| `no longer has ..., which the patch cannot work without` | BitChord removed something the extension calls. Find its replacement or add a bridge to it |
| `this app version has no ...` | An unused method was removed by BitChord's build. The patch adds an empty one; check what relied on it |
| It patches but crashes | Run `tools/check_on_phone.py`, then read `adb logcat -b crash` |

### 3. Compare the old and the new code

```bash
java -cp morphe.jar tools/Disassemble.java BitChord-new.apk PlaybackService resolveWithModulePriority
```

Run it on 1.12 and on the new APK and diff the two. Register numbers and lambda names differ everywhere, so
look at the order of the calls. Find new places by what the code does: strings, method names that BitChord
itself gives, types. A number that the compiler chose breaks again in the next release.

### 4. Make the change

The patches exist in two layers:

| Layer | Contents | Change it by |
| --- | --- | --- |
| Base, v2.2 | Regular patches (compiled v2.1 plus the edits in `buildSrc/.../LegacyTransform.kt`), universal patches (`src/main/`), Telegram extension (compiled only) | `./gradlew buildBundle`; needs a GitHub token for Morphe Patcher, see the README |
| Fixes, `telegram-fixes/` | Everything since v2.2: the fast start and the automatic switch to lossless | `python3 telegram-fixes/build.py ...`; needs only the jars, takes a minute |

Prefer the second layer. `PlaybackHooks.java` shows how a new hook gets into the compiled patches without
Gradle: write it in Java, let `EditPatch.java` call it, and let `build.py` pack it. For a hook that the
universal patch does in a `LegacyHooks` method, you can also replace that method in the first layer.

- A changed base has to keep the fixes: run `build.py` on the new base. It accepts only a base whose manifest
  says `v2.2`, and `BundleTest` and `gradle.properties` name that version too. Change all of them together.
- A bundle has every patch twice: in `classes.dex` for Morphe Manager on the phone and as `.class` files for
  Morphe Desktop. Change both. A test on the PC tells you nothing about a wrong `classes.dex`.
- `EditExtension.java` and `EditPatch.java` stop when the code isn't what they expect. Keep it that way: count
  the edits, and fail loudly.
- Morphe Manager may bring an older Morphe Patcher than your `morphe.jar`. The bundle promises to work with 2.0.1,
  so use only what that version has. The Gradle tests run with 2.0.1 and 2.9.1.
- A hook that is nice to have must never stop the patch: catch the failure, put back what was changed, log a
  line. `OptionalHooks` does this in the base.
- The owner has a source tree of an earlier release (1.0.20) on their PC with a readable `TelegramPatch.kt`
  and the extension's Java. Ask for it. It explains almost everything, but it isn't exactly what is compiled:
  the archiver links, for one, are missing in it. When they disagree, the compiled code is right.

### 5. Prove it, then measure it

1. `build.py` runs `PicksTest` and `HeadStartTest` first. All checks must pass.
2. Patch 1.12 and the new version again. 1.12 must give the same hook list as before.
3. Run these with a phone connected. They install nothing, need no root and take half a minute each:

   ```bash
   python3 tools/check_on_phone.py universal.apk --r8 r8.jar --android android.jar --java-home JDK
   ```

   ```bash
   python3 tools/title_test.py universal.apk --r8 r8.jar --android android.jar --java-home JDK
   ```

4. Update the app and measure, see [Test on a phone](#test-on-a-phone).

### 6. Release

Ask the owner first. Give the release a new version number, build from the files as they are on GitHub, and
compare the hash with the file you tested. Say in the notes what you measured and what you didn't.

Nothing public may name the owner's bots, groups, channels or server. That includes commit messages.

## The fast start

### The numbers to keep

Median seconds from choosing a song until it plays in lossless, from BitChord's own log, one phone, mobile data:

| | v2.4 | v2.5 to v2.7 | Limit in `latency.py` |
| --- | --- | --- | --- |
| Next song in the queue | 1.45 | **0.15** | 0.3 |
| Song tapped in the search | 1.83 | **0.94** | 1.2 |

In v2.5, 23 of 25 "next" songs were lossless from their first sound. One of the other two was skipped to before
its opening was loaded, and for one BitChord's own lookup came back empty. Both started on YouTube and switched
2 to 3 seconds later. A song now and then like this is normal.

### Why BitChord is slow by itself

BitChord asks YouTube and Telegram for a song **at the same time and plays whichever answers first**. The other
answer is only used to swap the better copy in later. YouTube usually wins, so an archived song starts in lossy
and changes under the listener. BitChord does this even for songs that are only next in line, where nobody is
waiting. And if Telegram answers before any audio is on the phone, it wins the race and then stalls.

### The links of the chain

All of them have to work. A lost link shows no error, only slower songs.

| Link | What it does | Needs from BitChord | If it is lost |
| --- | --- | --- | --- |
| `HeadStart.hold()`, put in by `PlaybackHooks` | Between "asked both" and "take the first answer", waits for Telegram's: long for the next song, a moment for a tapped one | `PlaybackService.*resolveWithModulePriority`: the call `NerdStats.onLosslessRaceStart(id)`, then two `JobKt.async$default`, the first one being the Telegram lookup, then the select | Next song back to about 1.5 s. The patch log says so |
| `HeadStart.state()`, called by `PlaybackPolicy.onState()` | Knows which song plays now, so that `hold()` can tell "next" from "tapped" | The hook "Playback policy": `PlaybackService$playbackListener$1.onIsPlayingChanged` and `onTrackBecameCurrent` | `hold()` returns at once, always. Looks like the line above, but the log says the hook is there |
| `HeadStart.ready()`, called by `InternalAddon.body()` | Answers BitChord only when the opening of the file is on the phone. On a slow connection it lets YouTube go first | The addon request hook, `AddonClient.body` | Songs win the race and then stall |
| `Preload` | 4 seconds into a song, loads the opening of the next one. Takes the file that the archiver linked, otherwise searches by title | `Player.getNextMediaItemIndex()` and `getMediaItemAt()` | Next songs wait for the download |
| `Titles.same()`, used by `HeadStart` | Tells whether a running lookup is for the song that was just chosen. If not, the lookup is ended to free the connection | Nothing | A song whose file has another title, say in romaji, loses its own lookup when you press Next, and starts on YouTube |
| `PieceOrder` | Serves the pieces of a file in playing order | Nothing | Stalls soon after the start |
| Edit of `TelegramBridge.message()` | Loads a message before asking for its properties | Nothing; it is about Telegram's library | Songs no longer switch to lossless by themselves |

### Rules that keep it fast

The values and the reason for each are in the comments of `HeadStart.java` and `Preload.java`. Keep them unless a
measurement on a phone says otherwise. Behind them are these rules:

- **Wait long only if nobody is waiting.** The next song may take up to 12 s to look up, a tapped one 0.9 s,
  which is a little less than YouTube takes.
- **End every wait early.** `hold()` ends as soon as the lookup is over, found or not. Songs that aren't in the
  archive must start as fast as in the original app.
- **Give YouTube the connection when it is slow.** Below 400 kB/s the wait is skipped, or both sources get slower.
- **Load enough, not everything.** 512 kB of *music* is enough if it arrives three times faster than it plays,
  otherwise 2 MB. Pictures at the start of a file don't count as music (`musicStarts()`).
- **The song that plays comes first.** Loading the next one uses the lower priority and gives way.
- **An interrupted `hold()` must throw**, `InterruptedIOException`. Returning normally makes BitChord settle for
  YouTube.
- **Classes that BitChord's own code calls must be public.** `HeadStart` wasn't at first, and every song crashed.

### Tried and dropped

These didn't measure faster, so don't spend time on them again: loading on after the answer was given, and
preloading the first results of a search.

## Known gaps

- **"Install as Bitchord+" lists only 1.12 and 1.11.1**, and has no universal version. Morphe Manager won't
  offer it for a newer BitChord, and without it the app gets another package name, so the owner's Bitchord+
  can't be updated. Add each new version to `BitChordTargets.pinned()` in the base, and to `BundleTest`. The
  regular patches share that list, so they appear for the new version too: test that they work on it, or give
  this patch its own list.
- **Signs inside a word:** BitChord searches for `ewa` if a title says "E-Wa", and for `runrunrun` if it says
  "Run,Run,Run!". The index of files doesn't have those words, so such a song is found only once the archiver
  has linked it. New words would need a new index on every phone.

## Where the patches touch BitChord

Names on the left are those in the `skipped "..."` messages. `tools/hooks-1.12-*.txt` has all of them.

| Hook | Place in BitChord | Without it |
| --- | --- | --- |
| Addon requests (required) | `data.sources.addon.AddonClient.body`; its coroutine sits in a class with a random name | No Telegram at all |
| Data source (required) | Constructor of `androidx.media3.datasource.ResolvingDataSource` | No playback from Telegram |
| Startup (required) | `BitChordApplication.onCreate` | No Telegram at all |
| Playback policy | `PlaybackService$playbackListener$1.onIsPlayingChanged` and `.onTimelineChanged`, `PlaybackService.onTrackBecameCurrent` | **Fast start gone**; missing songs aren't requested |
| `hold()` | `PlaybackService.*resolveWithModulePriority` | **Fast start of the next song gone** |
| Stricter title match | `data.sources.TrackMatcher.best` and `.ranked` | Wrong songs can play |
| Smooth quality upgrade | `PlaybackService$smoothSwapCurrentTrackVersion$1`, `PlaybackService$swapIn$6`, `PrecisionAudioSink.getCurrentPositionUs` | A longer gap when a song switches to lossless |
| Settings row | `ui.screens.*.AccountAndScrobblingScreen`, `SettingsSheetKt.SettingsRow` | A separate "Telegram for BitChord" icon is added instead |
| Direct downloads | The coroutine that downloads a song | Songs can't be downloaded from Telegram |
| Surround downmix | `playback.audio.PrecisionAudioSink` | Surround files don't play properly on two speakers |
| Playback statistics, Format legend, Sources row, Addon update check | `PlayerControlsKt`, `SongTextKt`, `SourcesScreenKt`, `SourceConfig` | Only what is shown |

In the regular patch, a failure of any of them fails the whole patch. `hold()` is the only exception.

## The "Picked for you" playlist

The archiver makes a list of about 120 songs every morning (`GET <webhook>/picks?day=<the day we have>`). `Picks.java`
keeps it as a playlist in BitChord's Library, always with the same ID. `Picks.check()` runs when BitChord comes to the
front and when the archiver connects (edits of `TelegramLifecycle.onActivityResumed()` and
`TelegramBridge.syncMappingsFromServer()`), and asks at most every 15 minutes.

| Way in | Needs from BitChord | If it is lost |
| --- | --- | --- |
| `show()`: into the running app | `LocalPlaylistStore._playlists`, `LocalPlaylist(id, title, songs)`, and the constructor of `Song` that fills in default values. New fields of `Song` are no problem | The playlist appears after the next start. The log says `this BitChord can't take a playlist while it runs` |
| `store()`: into the saved playlists | Preferences `bitchord_local_playlists`, key `playlists_json` | No playlist. The log says `keeps its playlists in another place` |

BitChord has to go on reading what its earlier versions saved, so `store()` should outlive `show()`. If BitChord moves its
playlists, look at how it takes over the old ones and write the new form. `PicksTest` puts the playlist into 15 made-up
versions; add the new one's shape there. `tools/playlist_test.py` does it in the real app's code:

```bash
python3 tools/playlist_test.py universal.apk --r8 r8.jar --android android.jar --java-home JDK
```

The songs are ordinary BitChord songs with their YouTube IDs, not Telegram ones. So covers, history and the fast start work
as for any archived song.

## Song titles

A song can have three titles: in its own script, romanized and in English. BitChord shows one or two of them, and
the archived file may have another. Three things decide whether they meet:

| Step | Code | Rule |
| --- | --- | --- |
| Search | The index, by words. `ArchiveMappings`, by the archiver's links from video ID to file | A link is stored under every word BitChord may search for (`Titles.searched()`) |
| Name | `ArchiveMappings.apply()` | A linked file gets BitChord's title and artist unless it has both already (`Titles.named()`). BitChord refuses it otherwise |
| Check | `TelegramMatch.accepts()`, then BitChord's `TrackMatcher.best()` | Same title within 10 s, or a contained one within 3 s. `Titles.differ()` refuses two recordings that this would mix up, and `Titles.byAnother()` files by another artist |

- **Found by title:** the same title; `踊り子 - Odoriko` against the romaji half; kana against romaji (`コイコガレ` /
  `Koi Kogare`).
- **Found only by a link:** kanji against romaji (`夜に駆ける` / `Yoru ni Kakeru`), as the reading of kanji can't be
  worked out from the letters; translations (`アイドル` / `Idol`); `踊り子 (Odoriko)` against `Odoriko`, because
  BitChord doesn't search for what is in brackets; files that name a wrong artist. Also every title in a script with
  separate vowel signs, such as Hindi, Bengali, Tamil and Thai: BitChord drops the signs from its search words.
- **Never the same:** `P3 Fes` and `P3 Fes -Reload-`, 89 and 88 seconds long. `-...-` and `～...～` behind a title name
  a version. `学園の記憶 (P3R ver.)` and `この不思議な感覚 (P3R ver.)`: what both have in brackets is no translation.
- **Not by another artist:** BitChord itself takes a file by anyone if its length is within 2 s, because names can be
  written in many ways. That gave "Bin Tere" by one band the song "Bin Tere Sanam" by another. Now the names have
  to share something. Two scripts can't be compared (`藤井 風` / `Fujii Kaze`, but also a cover of `青花瓷` by `江晓悦` /
  `Jay Chou`): with an archiver the file is refused until it is linked, without one it is taken if the title is the
  same. A refused song isn't lost: the phone asks the archiver for it, which it doesn't do once something has
  matched.

Playing a wrong recording is worse than playing none. Before you change a rule here, add the case to
`tools/title_test.py` and see it fail.

## Test on a phone

- **Never uninstall the app**, and don't clear its data: the Telegram login would be gone. Update it in place.
  This works only if it is signed with the same key, so patch in Morphe Manager on the phone: add the new
  `.mpp` to the patch source, patch, install.
- Ask before you play songs. If the player shows "Listening together", others hear what you play.
- Use the normal search and albums, not the Addons tab, which is unreliable.
- The fast start is only visible with **archived songs that weren't played recently**. Cached ones are fast in
  every build.
- Songs that aren't archived yet, or that BitChord has in its own cache, start on YouTube in every build. The log
  tells: `found 0 files`, or `from cache and was never resolved`. Leave them out of the numbers.
- Read times from BitChord's log, not from the screen: open the player, **More > Copy log**, 10 to 15 seconds after
  the song started. `adb logcat` doesn't have these lines. Save each log as a text file, then:

  ```bash
  python3 tools/latency.py folder-with-logs
  ```

- Compare builds on the same connection and by turns. One slow song proves nothing; the median of ten does.
- Songs from Telegram use a lot of data, 20 to 100 MB each. Prefer Wi-Fi.

Lines worth knowing in that log:

| Line | Meaning |
| --- | --- |
| `track selected: ID (reason=2)` | The clock starts. 1: the song before it ended, 2: Next, 3: tapped |
| `ID <- audio/flac` or `audio/alac` right after it | Lossless from the first sound |
| `Unofficial Telegram was waited for N ms` | `hold()` works |
| `Unofficial Telegram has the start of the next song` | `Preload` works |
| `Unofficial Telegram had the start of 'X' after N ms` | `HeadStart.ready()` works; 0 ms means it was preloaded |
| `upgraded to FLAC ... at N ms (Unofficial Telegram)` | Started on YouTube, switched later |
| `Unofficial Telegram skipped 'X'` | The title or length didn't match |

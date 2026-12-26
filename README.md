# BitChord Morphe Patches

[Morphe](https://github.com/MorpheApp) patches for [BitChord](https://github.com/TeamBitChord/BitChord):
play music from your own Telegram channels, and copy song info with a long press.

> [!NOTE]
> Unofficial. Not affiliated with BitChord, Morphe or Telegram. Please do not report problems with a
> patched app to the BitChord team.

## Contents

- [Patches](#patches)
- [Requirements](#requirements)
- [Install](#install)
- [Set up Telegram](#set-up-telegram)
- [The "Picked for you" playlist](#the-picked-for-you-playlist)
- [Known limitations](#known-limitations)
- [Build from source](#build-from-source)
- [How it works](#how-it-works)
- [Support a new BitChord version](#support-a-new-bitchord-version)
- [License](#license)

## Patches

| Patch | BitChord versions | On by default | What it does |
| --- | --- | --- | --- |
| Unofficial Telegram music | 1.12, 1.11.1 | Yes | Search and play audio from your own Telegram channels |
| Copy song info on long press | 1.12, 1.11.1 | Yes | Long press to copy, see below |
| Install as Bitchord+ | 1.12, 1.11.1 | Yes | Installs next to the regular BitChord, under a name you choose |
| Unofficial Telegram music (Universal / Future versions) | Any | No | The same for versions not listed yet |
| Copy song info on long press (Universal / Future versions) | Any | No | The same for versions not listed yet |

Long presses:

| Where | Result |
| --- | --- |
| Song Info dialog, header | Copies `title - artist` |
| Song Info dialog, Album row | Copies `album - artist` |
| Now Playing, title or artist | Requests the song from your archiver webhook |
| Album page, title or artist | Requests the album from your archiver webhook |

Use the regular patches for the versions they list, and the universal ones for anything newer. With both
selected, the universal one does nothing.

## Requirements

- Android 8 or newer
- An arm64 (`arm64-v8a`) phone for Telegram
- A BitChord APK from its [releases](https://github.com/TeamBitChord/BitChord/releases). Both the main
  download and the `_arm64-v8a` one work

## Install

Download `bitchord-patches-v2.7.mpp` from the [releases](https://github.com/Rocky9955/bitchord-morphe-patches/releases), then use either app.

**Morphe Manager, on the phone:** add the `.mpp` file as a patch source, select BitChord, choose the APK
and patch it.

**[Morphe Desktop](https://github.com/MorpheApp/morphe-desktop), on a computer:**

```bash
java -jar morphe-desktop-*-all.jar patch -p bitchord-patches-v2.7.mpp BitChord-v1.12.apk
```

Add `--striplibs arm64-v8a` for a much smaller APK. To update an installed app, sign with the same
keystore as before.

## Set up Telegram

1. Get an API ID and hash from <https://my.telegram.org/apps>.
2. In the patched app, open **Settings → Account & integrations → Unofficial Telegram**.
3. Enter them, sign in and choose your music chats.

They can also be set as patch options. Do not share an APK patched that way, as it contains them.

## The "Picked for you" playlist

An [archiver](https://github.com/Rocky9955/telegram-music-archiver) can choose about 120 songs every morning that it
saved for you and that you haven't played. The Telegram patch keeps them as a playlist in BitChord's Library, under
"On Device". For this, connect the archiver's webhook in **Unofficial Telegram**, and turn on "Picked for you" in the
archiver's settings with your ListenBrainz user name.

## Known limitations

- A file named otherwise than BitChord names the song, say in romaji or English instead of Japanese, or under
  another artist, is found only once an archiver has linked the two. Titles in both scripts, like
  `踊り子 - Odoriko`, are found by themselves.
- Telegram login and playback need an account, so the automated tests do not cover them.
- If a future BitChord version changes its player, songs may start on YouTube and switch to lossless a moment
  later, as before v2.5. The patch log then says "Songs next in line start as BitChord does it".
- If a future BitChord version changes its playlists, "Picked for you" may appear only after BitChord's next start. If it
  keeps them in another place, the patch leaves them alone and says so in BitChord's log.
- The universal patches skip a feature whose place in the app is gone. If a class that the Telegram
  extension uses is gone, they refuse to patch and name it.

## Build from source

Needs JDK 21, Bash and `curl`. Morphe Patcher comes from GitHub Packages, so put `gpr.user` and `gpr.key`
(a token with `read:packages`) in `~/.gradle/gradle.properties`, or publish it to your local Maven repository.

```bash
scripts/fetch-apks.sh     # BitChord releases the tests patch, 750 MB
```

```bash
./gradlew buildBundle     # runs all tests, then writes dist/bitchord-patches-v2.2.mpp
```

This builds v2.2. `telegram-fixes/build.py` tests the changes v2.7 makes to the compiled Telegram patches
and their extension and applies them to the v2.2 release, which gives the same file as the v2.7 release. Its header
lists the jars it needs:

```bash
python3 telegram-fixes/build.py bitchord-patches-v2.2.mpp --morphe morphe-desktop-all.jar \
  --r8 r8.jar --android android.jar --json json.jar
```

Optionally, let Android's own verifier check every patched app. This needs root, for a chroot:

```bash
scripts/setup-art.sh
```

```bash
./gradlew buildBundle -PartVerifier=$PWD/scripts/art-verify.sh
```

## How it works

| Path | Contents |
| --- | --- |
| `legacy/` | The v2.1 bundle, which only exists in compiled form |
| `buildSrc/` | `LegacyTransform`, the short list of edits made to the v2.1 classes |
| `src/main/` | The universal patches and shared code |
| `extension/` | Code the universal song info patch adds to the app |
| `telegram-fixes/` | The changes v2.7 makes to the Telegram patches and their extension, and the script that applies them |
| `instructions.md`, `tools/` | How to fix the patches for a new BitChord version, written for AI agents, and what helps with it |
| `docs/performance/` | A flamegraph of BitChord and how long songs take to start |
| `src/test/` | Tests that patch real BitChord releases |
| `scripts/` | APK download and Android verifier |

The regular patches are those of v2.1 with a few edits, so on BitChord 1.11.1 they produce the same app as
v2.1, which a test checks. The universal patches find code by what it does and by names BitChord itself
gives it, as the names the compiler makes up differ in each release.

The tests run with Morphe Patcher 2.0.1 and 2.9.1, on BitChord 1.8.1 to 1.12 and on rewritten builds that
stand in for future versions.

## Support a new BitChord version

1. Add its APK to `scripts/fetch-apks.sh` and its version to the tests.
2. If the tests of the regular patches pass, add the version to `BitChordTargets.pinned`.
3. If a universal patch logs a skipped hook, its name says what changed in the app.
4. Follow [instructions.md](instructions.md) for the steps, the pitfalls and how to keep songs starting fast.

## License

[GPL-3.0](LICENSE). See [NOTICE](NOTICE) for the projects this builds on.

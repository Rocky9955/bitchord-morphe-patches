package app.bitchord.patches;

import app.morphe.patcher.patch.BytecodePatchContext;

/**
 * Names for the v2.1 hooks, which are lambdas in the compiled bundle that LegacyTransform makes
 * accessible. In Java, as Kotlin does not see methods its metadata does not list.
 */
final class LegacyHooks {
    private LegacyHooks() {
    }

    static void directDownloads(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$11(context);
    }

    static void settingsRow(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$12(context);
    }

    static void sourcesRow(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$13(context);
    }

    static void addonUpdateCheck(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$14(context);
    }

    static void playbackPolicy(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$15(context);
    }

    static void playbackStatistics(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$16(context);
    }

    static void surroundDownmix(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$17(context);
    }

    static void smoothUpgrade(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$18(context);
    }

    static void formatLegend(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$19(context);
    }

    static void stricterMatch(BytecodePatchContext context) {
        UniversalTelegramPatchKt.universalTelegramPatch$lambda$0$0$20(context);
    }
}

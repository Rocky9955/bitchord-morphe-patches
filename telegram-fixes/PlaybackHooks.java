package app.bitchord.patches;

import app.morphe.patcher.extensions.InstructionExtensions;
import app.morphe.patcher.patch.BytecodePatchContext;
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;

import java.util.ArrayList;
import java.util.List;

/** Hooks in BitChord's player that the patches of v2.2 don't have. */
public final class PlaybackHooks {
    private static final String SERVICE = "Lcom/music/bitchord/playback/PlaybackService;";

    private PlaybackHooks() {}

    /**
     * BitChord asks YouTube and Telegram for a song at the same time and takes the first answer.
     * Between asking and taking, HeadStart.hold() may wait for Telegram's.
     */
    public static void waitForTelegram(BytecodePatchContext context) {
        boolean inserted = false;
        try {
            for (MutableMethod method : context.mutableClassDefBy(SERVICE).getMethods())
                if (!inserted
                        && method.getName().endsWith("resolveWithModulePriority")
                        && method.getImplementation() != null) inserted = insert(method);
        } catch (RuntimeException changed) {
            // Everything else works without this hook, so it must not stop the patch.
        }
        if (inserted)
            System.out.println("Songs next in line wait for their Telegram copy");
        else System.out.println("Songs next in line start as BitChord does it: its player changed");
    }

    private static boolean insert(MutableMethod method) {
        List<Instruction> code = new ArrayList<>();
        method.getImplementation().getInstructions().forEach(code::add);
        int video = -1, lookup = -1, asked = 0;
        for (int i = 0; i < code.size(); i++) {
            String call = reference(code.get(i));
            if (call.endsWith("NerdStats;->onLosslessRaceStart(Ljava/lang/String;)V"))
                video = ((FiveRegisterInstruction) code.get(i)).getRegisterC();
            if (video < 0 || !call.startsWith("Lkotlinx/coroutines/JobKt;->async$default(")) continue;
            if (code.get(i + 1).getOpcode() != Opcode.MOVE_RESULT_OBJECT) return false;
            int result = ((OneRegisterInstruction) code.get(i + 1)).getRegisterA();
            if (++asked == 1) {
                lookup = result;
                continue;
            }
            // The lookup is what the select that follows awaits first.
            if (lookup == result || video > 15 || lookup > 15) return false;
            for (int k = i + 2; k < code.size() && k < i + 12; k++)
                if (reference(code.get(k)).endsWith("->getOnAwaitInternal()Lokio/internal/DefaultSocket;")
                        || reference(code.get(k)).contains("getOnAwait")) {
                    if (((FiveRegisterInstruction) code.get(k)).getRegisterC() != lookup) return false;
                    InstructionExtensions.INSTANCE.addInstructions(
                            method,
                            i + 2,
                            "invoke-static {v" + video + ", v" + lookup
                                    + "}, Lapp/bitchord/telegram/HeadStart;->hold(Ljava/lang/String;Ljava/lang/Object;)V");
                    return true;
                }
            return false;
        }
        return false;
    }

    private static String reference(Instruction instruction) {
        return instruction instanceof ReferenceInstruction
                ? ((ReferenceInstruction) instruction).getReference().toString()
                : "";
    }
}

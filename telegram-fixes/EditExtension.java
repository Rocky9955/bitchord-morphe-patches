import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction;
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation;
import com.android.tools.smali.dexlib2.builder.instruction.*;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference;
import com.android.tools.smali.dexlib2.writer.io.FileDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Edits the compiled Telegram extension of v2.2: EditExtension in.dex added.dex out.dex, where
 * added.dex holds HeadStart, Preload, PieceOrder, Titles and Picks. Stops when the code isn't what it expects.
 */
public class EditExtension {
    static final String P = "Lapp/bitchord/telegram/";
    static final String JSON = "Lorg/json/JSONObject;";
    static final String SONG = "Lcom/music/bitchord/data/model/Song;";
    static final String TARGET = "Lcom/music/bitchord/data/sources/TrackMatcher$Target;";
    static final String PLAYER = "Landroidx/media3/common/Player;";
    static final String FUTURE = "Ljava/util/concurrent/CompletableFuture;";
    static final String TIME_UNIT = "Ljava/util/concurrent/TimeUnit;";

    static int edits;

    public static void main(String[] args) throws Exception {
        Opcodes opcodes = Opcodes.forApi(26);
        DexPool pool = new DexPool(opcodes);
        Set<String> names = new HashSet<>();
        for (ClassDef c : DexFileFactory.loadDexFile(new File(args[0]), opcodes).getClasses()) {
            names.add(c.getType());
            pool.internClass(edit(c));
        }
        for (ClassDef c : DexFileFactory.loadDexFile(new File(args[1]), opcodes).getClasses()) {
            check(names.add(c.getType()), c.getType() + " is already there");
            pool.internClass(c);
        }
        check(edits == 10, edits + " of 10 edits made");
        pool.writeTo(new FileDataStore(new File(args[2])));
    }

    static ClassDef edit(ClassDef c) {
        switch (c.getType().substring(c.getType().lastIndexOf('/') + 1)) {
            case "TelegramBridge;":
                return edit(
                        edit(c, "message", 3, EditExtension::loadMessageFirst),
                        "syncMappingsFromServer",
                        0,
                        EditExtension::askForPicks);
            case "TelegramLifecycle;":
                return edit(c, "onActivityResumed", 1, EditExtension::askForPicks);
            case "InternalAddon;":
                return edit(c, "body", 2, EditExtension::waitForOpening);
            case "PlaybackPolicy;":
                return edit(c, "onState", 2, EditExtension::reportState);
            case "TelegramStreamCoordinator;":
                return edit(c, "winner", 1, EditExtension::servePiecesInOrder);
            case "TelegramMatch;":
                return edit(
                        edit(c, "accepts", 4, EditExtension::tellRecordingsApart),
                        "filter",
                        2,
                        EditExtension::lookAtTheArtist);
            case "ArchiveMappings;":
                return edit(c, "apply", 2, EditExtension::renameLinkedFiles);
            case "ArchiveMappings$Entry;":
                return edit(c, "<init>", 7, EditExtension::storeWordsAsSearched);
            default:
                return c;
        }
    }

    interface Edit {
        void apply(Method method, MutableMethodImplementation code);
    }

    static ClassDef edit(ClassDef c, String name, int parameters, Edit edit) {
        List<Method> methods = new ArrayList<>();
        for (Method m : c.getMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().size() == parameters) {
                MutableMethodImplementation code =
                        new MutableMethodImplementation(m.getImplementation());
                edit.apply(m, code);
                edits++;
                m =
                        new ImmutableMethod(
                                m.getDefiningClass(),
                                m.getName(),
                                m.getParameters(),
                                m.getReturnType(),
                                m.getAccessFlags(),
                                m.getAnnotations(),
                                m.getHiddenApiRestrictions(),
                                code);
            }
            methods.add(m);
        }
        return new ImmutableClassDef(
                c.getType(),
                c.getAccessFlags(),
                c.getSuperclass(),
                c.getInterfaces(),
                c.getSourceFile(),
                c.getAnnotations(),
                c.getFields(),
                methods);
    }

    /**
     * message() sent GetMessage and GetMessageProperties together. TDLib answers the second with
     * "400: Message not found" until the first has loaded the message, so wait for it in between.
     */
    static void loadMessageFirst(Method method, MutableMethodImplementation code) {
        int at = find(code, "Lorg/drinkless/tdlib/TdApi$GetMessageProperties;");
        Instruction before = code.getInstructions().get(at - 1);
        check(
                code.getInstructions().get(at).getOpcode() == Opcode.NEW_INSTANCE
                        && before.getOpcode() == Opcode.MOVE_RESULT_OBJECT,
                "message()");
        int message = ((OneRegisterInstruction) before).getRegisterA();
        int unit = ((OneRegisterInstruction) code.getInstructions().get(at)).getRegisterA();
        check(message == 0 && unit == 1, "registers of message()"); // v6 and v7 are free there
        code.addInstruction(
                at,
                new BuilderInstruction21c(
                        Opcode.SGET_OBJECT,
                        unit,
                        new ImmutableFieldReference(TIME_UNIT, "MILLISECONDS", TIME_UNIT)));
        code.addInstruction(at + 1, new BuilderInstruction21s(Opcode.CONST_WIDE_16, 6, 15000));
        code.addInstruction(
                at + 2,
                new BuilderInstruction35c(
                        Opcode.INVOKE_VIRTUAL,
                        4,
                        message,
                        6,
                        7,
                        unit,
                        0,
                        new ImmutableMethodReference(
                                FUTURE, "get", List.of("J", TIME_UNIT), "Ljava/lang/Object;")));

        // Errors of the new call go where those of the original ones go.
        var tries = method.getImplementation().getTryBlocks();
        check(
                tries.size() == 1 && tries.get(0).getExceptionHandlers().size() == 1,
                "handlers of message()");
        int handler = -1;
        for (int k = 0; k < code.getInstructions().size(); k++)
            if (code.getInstructions().get(k).getOpcode() == Opcode.MOVE_EXCEPTION) {
                check(handler < 0, "one handler in message()");
                handler = k;
            }
        code.addCatch(
                tries.get(0).getExceptionHandlers().get(0).getExceptionType(),
                code.newLabelForIndex(at + 2),
                code.newLabelForIndex(at + 3),
                code.newLabelForIndex(handler));
    }

    /** bridge.warmTrack(row) becomes header = HeadStart.ready(bridge, row, header). */
    static void waitForOpening(Method method, MutableMethodImplementation code) {
        int at = find(code, P + "TelegramBridge;->warmTrack(" + JSON + ")V");
        var warm = (FiveRegisterInstruction) code.getInstructions().get(at);
        int bridge = warm.getRegisterC(), row = warm.getRegisterD(), header = -1;
        for (int k = at; k > 0 && header < 0; k--)
            if (reference(code, k)
                    .equals(P + "FormatProbe;->get(Ljava/lang/String;)" + JSON))
                header =
                        ((OneRegisterInstruction) code.getInstructions().get(k + 1)).getRegisterA();
        check(header >= 0 && header < 16 && header != bridge && header != row, "body()");
        code.replaceInstruction(
                at,
                new BuilderInstruction35c(
                        Opcode.INVOKE_STATIC,
                        3,
                        bridge,
                        row,
                        header,
                        0,
                        0,
                        new ImmutableMethodReference(
                                P + "HeadStart;",
                                "ready",
                                List.of(P + "TelegramBridge;", JSON, JSON),
                                JSON)));
        code.addInstruction(
                at + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, header));
    }

    /** The method starts with Picks.check(). */
    static void askForPicks(Method method, MutableMethodImplementation code) {
        code.addInstruction(
                0,
                new BuilderInstruction35c(
                        Opcode.INVOKE_STATIC,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        new ImmutableMethodReference(P + "Picks;", "check", List.of(), "V")));
    }

    /** onState(player, playing) starts with HeadStart.state(player, playing). */
    static void reportState(Method method, MutableMethodImplementation code) {
        code.addInstruction(
                0,
                new BuilderInstruction3rc(
                        Opcode.INVOKE_STATIC_RANGE,
                        code.getRegisterCount() - 2,
                        2,
                        new ImmutableMethodReference(
                                P + "HeadStart;", "state", List.of(PLAYER, "Z"), "V")));
    }

    /** In winner(), reader.id > best.id becomes PieceOrder.before(reader, best). */
    static void servePiecesInOrder(Method method, MutableMethodImplementation code) {
        String registration = P + "TelegramStreamCoordinator$Registration;";
        int at = -1;
        for (int k = 0; k < code.getInstructions().size() && at < 0; k++)
            if (reference(code, k).equals(registration + "->id:J")) at = k;
        var i = code.getInstructions();
        check(
                at >= 0
                        && reference(code, at + 1).equals(registration + "->id:J")
                        && i.get(at + 2).getOpcode() == Opcode.CMP_LONG
                        && i.get(at + 3).getOpcode() == Opcode.IF_LEZ,
                "winner()");
        int reader = ((TwoRegisterInstruction) i.get(at)).getRegisterB();
        int best = ((TwoRegisterInstruction) i.get(at + 1)).getRegisterB();
        int result = ((OneRegisterInstruction) i.get(at + 3)).getRegisterA();
        var otherwise = ((BuilderOffsetInstruction) i.get(at + 3)).getTarget();
        code.replaceInstruction(
                at,
                new BuilderInstruction35c(
                        Opcode.INVOKE_STATIC,
                        2,
                        reader,
                        best,
                        0,
                        0,
                        0,
                        new ImmutableMethodReference(
                                P + "PieceOrder;",
                                "before",
                                List.of(registration, registration),
                                "Z")));
        code.replaceInstruction(at + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT, result));
        code.replaceInstruction(
                at + 3, new BuilderInstruction21t(Opcode.IF_EQZ, result, otherwise));
        code.removeInstruction(at + 2);
    }

    /**
     * apply() gave a linked file BitChord's title only if the two were too different for
     * TelegramMatch.accepts(). BitChord itself is stricter, and looks at the artist too.
     */
    static void renameLinkedFiles(Method method, MutableMethodImplementation code) {
        int at = find(code, P + "TelegramMatch;->accepts(Ljava/lang/String;Ljava/lang/Integer;Ljava/lang/String;I)Z");
        int row = code.getRegisterCount() - 2, entry = row + 1;
        check(entry < 16 && code.getInstructions().get(0).getOpcode() == Opcode.IF_EQZ, "apply()");
        code.replaceInstruction(
                at,
                new BuilderInstruction35c(
                        Opcode.INVOKE_STATIC,
                        2,
                        row,
                        entry,
                        0,
                        0,
                        0,
                        new ImmutableMethodReference(
                                P + "Titles;",
                                "named",
                                List.of(JSON, P + "ArchiveMappings$Entry;"),
                                "Z")));
    }

    /** accepts(wanted, seconds, got, length) starts with: if (Titles.differ(wanted, got)) return false. */
    static void tellRecordingsApart(Method method, MutableMethodImplementation code) {
        int wanted = code.getRegisterCount() - 4, got = wanted + 2;
        check(wanted > 0 && got < 16, "registers of accepts()");
        code.addInstruction(0, new BuilderInstruction35c(
                Opcode.INVOKE_STATIC,
                2,
                wanted,
                got,
                0,
                0,
                0,
                new ImmutableMethodReference(
                        P + "Titles;", "differ", List.of("Ljava/lang/String;", "Ljava/lang/String;"), "Z")));
        code.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
        code.addInstruction(2, new BuilderInstruction21t(Opcode.IF_EQZ, 0, code.newLabelForIndex(2)));
        code.addInstruction(3, new BuilderInstruction11n(Opcode.CONST_4, 0, 0));
        code.addInstruction(4, new BuilderInstruction11x(Opcode.RETURN, 0));
    }

    /** In filter(), accepts(target.title, target.durationSec, song.title, seconds) becomes Titles.fits(). */
    static void lookAtTheArtist(Method method, MutableMethodImplementation code) {
        int at = find(code, P + "TelegramMatch;->accepts(Ljava/lang/String;Ljava/lang/Integer;Ljava/lang/String;I)Z");
        int seconds = ((FiveRegisterInstruction) code.getInstructions().get(at)).getRegisterF();
        Instruction title = code.getInstructions().get(at - 1), wanted = code.getInstructions().get(at - 3);
        check(reference(code, at - 1).equals(SONG + "->title:Ljava/lang/String;")
                && reference(code, at - 3).equals(TARGET + "->title:Ljava/lang/String;"), "filter()");
        int song = ((TwoRegisterInstruction) title).getRegisterB();
        int target = ((TwoRegisterInstruction) wanted).getRegisterB();
        code.replaceInstruction(at, new BuilderInstruction35c(
                Opcode.INVOKE_STATIC,
                3,
                target,
                song,
                seconds,
                0,
                0,
                new ImmutableMethodReference(P + "Titles;", "fits", List.of(TARGET, SONG, "I"), "Z")));
    }

    /** A link was stored under 'e' and 'wa' for 'E-Wa', but BitChord searches for 'ewa'. */
    static void storeWordsAsSearched(Method method, MutableMethodImplementation code) {
        int changed = 0;
        for (int k = 0; k < code.getInstructions().size(); k++)
            if (reference(code, k).equals(P + "TrackNames;->words(Ljava/lang/String;)Ljava/util/List;")) {
                int text = ((FiveRegisterInstruction) code.getInstructions().get(k)).getRegisterC();
                code.replaceInstruction(
                        k,
                        new BuilderInstruction35c(
                                Opcode.INVOKE_STATIC,
                                1,
                                text,
                                0,
                                0,
                                0,
                                0,
                                new ImmutableMethodReference(
                                        P + "Titles;",
                                        "searched",
                                        List.of("Ljava/lang/String;"),
                                        "Ljava/util/List;")));
                changed++;
            }
        check(changed == 2, "words of a link");
    }

    static int find(MutableMethodImplementation code, String reference) {
        int found = -1;
        for (int k = 0; k < code.getInstructions().size(); k++)
            if (reference(code, k).equals(reference)) {
                if (found < 0) found = k;
                else if (!reference.endsWith(";")) check(false, reference + " is used twice");
            }
        check(found >= 0, reference + " is not used");
        return found;
    }

    static String reference(MutableMethodImplementation code, int index) {
        Instruction i = code.getInstructions().get(index);
        return i instanceof ReferenceInstruction
                ? ((ReferenceInstruction) i).getReference().toString()
                : "";
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("Unexpected code: " + what);
    }
}

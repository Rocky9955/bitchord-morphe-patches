import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference;
import com.android.tools.smali.dexlib2.writer.io.FileDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import jdk.internal.org.objectweb.asm.ClassReader;
import jdk.internal.org.objectweb.asm.ClassVisitor;
import jdk.internal.org.objectweb.asm.ClassWriter;
import jdk.internal.org.objectweb.asm.MethodVisitor;
import jdk.internal.org.objectweb.asm.Opcodes;

/**
 * Makes the compiled Telegram patch of v2.2 call PlaybackHooks.waitForTelegram() too: EditPatch
 * in.dex added.dex out.dex in.class out.class. Morphe Manager reads the dex, Morphe Desktop the class.
 */
public class EditPatch {
    static final String PATCH = "app/bitchord/patches/TelegramPatchKt";
    static final String METHOD = "addStricterTelegramMatch";
    static final String HOOKS = "app/bitchord/patches/PlaybackHooks";
    static final String HOOK = "waitForTelegram";
    static final String CONTEXT = "Lapp/morphe/patcher/patch/BytecodePatchContext;";

    static int edits;

    public static void main(String[] args) throws Exception {
        var in = DexFileFactory.loadDexFile(new File(args[0]), null);
        DexPool pool = new DexPool(in.getOpcodes());
        for (ClassDef c : in.getClasses())
            pool.internClass(c.getType().equals("L" + PATCH + ";") ? edit(c) : c);
        for (ClassDef c : DexFileFactory.loadDexFile(new File(args[1]), in.getOpcodes()).getClasses())
            pool.internClass(c);
        pool.writeTo(new FileDataStore(new File(args[2])));

        Files.write(Path.of(args[4]), edit(Files.readAllBytes(Path.of(args[3]))));
        if (edits != 2) throw new IllegalStateException(edits + " of 2 edits made");
    }

    static ClassDef edit(ClassDef c) {
        List<Method> methods = new ArrayList<>();
        for (Method m : c.getMethods()) {
            if (m.getName().equals(METHOD) && m.getParameterTypes().toString().equals("[" + CONTEXT + "]")) {
                var code = new MutableMethodImplementation(m.getImplementation());
                code.addInstruction(
                        0,
                        new BuilderInstruction3rc(
                                Opcode.INVOKE_STATIC_RANGE,
                                code.getRegisterCount() - 1,
                                1,
                                new ImmutableMethodReference(
                                        "L" + HOOKS + ";", HOOK, List.of(CONTEXT), "V")));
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

    static byte[] edit(byte[] in) {
        ClassReader reader = new ClassReader(in);
        ClassWriter writer = new ClassWriter(reader, 0);
        reader.accept(
                new ClassVisitor(Opcodes.ASM8, writer) {
                    @Override
                    public MethodVisitor visitMethod(
                            int access, String name, String type, String signature, String[] thrown) {
                        MethodVisitor to = super.visitMethod(access, name, type, signature, thrown);
                        if (!name.equals(METHOD) || !type.equals("(" + CONTEXT + ")V")) return to;
                        edits++;
                        return new MethodVisitor(Opcodes.ASM8, to) {
                            @Override
                            public void visitCode() {
                                super.visitCode();
                                visitVarInsn(Opcodes.ALOAD, 0);
                                visitMethodInsn(Opcodes.INVOKESTATIC, HOOKS, HOOK, type, false);
                            }
                        };
                    }
                },
                0);
        return writer.toByteArray();
    }
}

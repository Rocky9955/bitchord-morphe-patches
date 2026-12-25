import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;

import java.io.File;
import java.util.TreeSet;

/** Every place where a patched BitChord calls the patch: java -cp morphe.jar HookList.java app.apk */
public class HookList {
    public static void main(String[] args) throws Exception {
        var calls = new TreeSet<String>();
        var apk = DexFileFactory.loadDexContainer(new File(args[0]), Opcodes.getDefault());
        for (String dex : apk.getDexEntryNames())
            for (ClassDef c : apk.getEntry(dex).getDexFile().getClasses()) {
                if (c.getType().startsWith("Lapp/bitchord/")) continue;
                for (Method m : c.getMethods()) {
                    if (m.getImplementation() == null) continue;
                    for (Instruction i : m.getImplementation().getInstructions())
                        if (i instanceof ReferenceInstruction r) {
                            String to = r.getReference().toString();
                            if (to.startsWith("Lapp/bitchord/") && to.contains("("))
                                calls.add(name(c.getType()) + "." + m.getName() + " -> "
                                        + name(to.substring(0, to.indexOf("->"))) + "."
                                        + to.substring(to.indexOf("->") + 2, to.indexOf('(')));
                        }
                }
            }
        System.out.print(String.join("\n", calls) + "\n"); // the same on every system, for diff
    }

    static String name(String type) {
        return type.replaceFirst("^L", "").replaceFirst(";$", "").replace('/', '.');
    }
}

import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Field;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.*;

import java.io.File;

/**
 * Prints the code of the classes whose name contains a text, and of one method if it is named too:
 * java -cp morphe.jar Disassemble.java app.apk PlaybackService [resolveWithModulePriority]. Reads an
 * APK or a single DEX file, such as extensions/telegram.mpe out of a .mpp.
 */
public class Disassemble {
    public static void main(String[] args) throws Exception {
        var file = DexFileFactory.loadDexContainer(new File(args[0]), Opcodes.getDefault());
        for (String dex : file.getDexEntryNames())
            for (ClassDef c : file.getEntry(dex).getDexFile().getClasses())
                if (c.getType().contains(args[1])) print(c, args.length > 2 ? args[2] : "");
    }

    static void print(ClassDef c, String only) {
        boolean any = only.isEmpty();
        for (Method m : c.getMethods()) any |= m.getName().contains(only) && m.getImplementation() != null;
        if (!any) return;
        System.out.println("\n#### " + c.getType() + " extends " + c.getSuperclass());
        if (only.isEmpty())
            for (Field f : c.getFields()) System.out.println("field " + f.getName() + " " + f.getType());
        for (Method m : c.getMethods()) {
            if (!m.getName().contains(only) || m.getImplementation() == null) continue;
            System.out.println("\n## " + m + "  registers=" + m.getImplementation().getRegisterCount());
            int at = 0;
            for (Instruction i : m.getImplementation().getInstructions()) {
                System.out.println(at + ": " + i.getOpcode().name + registers(i) + rest(i, at));
                at += i.getCodeUnits();
            }
        }
    }

    static String registers(Instruction i) {
        if (i instanceof FiveRegisterInstruction f) {
            int[] all = {f.getRegisterC(), f.getRegisterD(), f.getRegisterE(), f.getRegisterF(), f.getRegisterG()};
            var out = new StringBuilder(" {");
            for (int k = 0; k < f.getRegisterCount(); k++) out.append(k == 0 ? "v" : " v").append(all[k]);
            return out + "}";
        }
        if (i instanceof RegisterRangeInstruction r)
            return " {v" + r.getStartRegister() + " .. v" + (r.getStartRegister() + r.getRegisterCount() - 1) + "}";
        String out = i instanceof OneRegisterInstruction a ? " v" + a.getRegisterA() : "";
        if (i instanceof TwoRegisterInstruction b) out += " v" + b.getRegisterB();
        if (i instanceof ThreeRegisterInstruction c) out += " v" + c.getRegisterC();
        return out;
    }

    static String rest(Instruction i, int at) {
        String out = i instanceof WideLiteralInstruction w ? " #" + w.getWideLiteral() : "";
        if (i instanceof ReferenceInstruction r) out += " " + r.getReference();
        if (i instanceof OffsetInstruction o) out += " -> " + (at + o.getCodeOffset());
        return out;
    }
}

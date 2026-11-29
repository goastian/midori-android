package org.midorinext.build;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

final class GeckoSelectionActionPatch {
    static final String DELEGATE = "org/mozilla/geckoview/BasicSelectionActionDelegate";
    private static final String SELECTION = "org/mozilla/geckoview/GeckoSession$SelectionActionDelegate$Selection";

    private GeckoSelectionActionPatch() {}

    static byte[] apply(byte[] original) {
        ClassReader reader = new ClassReader(original);
        if (!reader.getClassName().equals(DELEGATE)) return original;

        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int[] patched = {0};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                    String signature, String[] exceptions) {
                MethodVisitor method = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (!name.equals("performAction") ||
                        !descriptor.equals("(Ljava/lang/String;Landroid/view/MenuItem;)Z")) return method;
                return new MethodVisitor(Opcodes.ASM9, method) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String name,
                            String descriptor, boolean isInterface) {
                        if (opcode == Opcodes.INVOKEVIRTUAL && owner.equals(SELECTION) &&
                                name.equals("execute") && descriptor.equals("(Ljava/lang/String;)V")) {
                            // Android may deliver a menu item after Gecko has replaced the selection.
                            Label available = new Label();
                            super.visitInsn(Opcodes.DUP2);
                            super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, SELECTION, "isActionAvailable",
                                    "(Ljava/lang/String;)Z", false);
                            super.visitJumpInsn(Opcodes.IFNE, available);
                            super.visitInsn(Opcodes.POP2);
                            super.visitInsn(Opcodes.ICONST_0);
                            super.visitInsn(Opcodes.IRETURN);
                            super.visitLabel(available);
                            super.visitFrame(Opcodes.F_FULL, 3,
                                    new Object[] {DELEGATE, "java/lang/String", "android/view/MenuItem"},
                                    2, new Object[] {SELECTION, "java/lang/String"});
                            patched[0]++;
                        }
                        super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
                    }
                };
            }
        }, 0);
        if (patched[0] != 1) {
            throw new IllegalStateException("GeckoView selection execution changed; review the action patch");
        }
        return writer.toByteArray();
    }
}

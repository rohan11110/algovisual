package com.dsaviz.agent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Rewrites one user class. Frames are kept, not recomputed: every inserted sequence leaves the
 * operand stack as it found it and contains no branches, so the existing stack map frames stay
 * valid. Only the one added exception handler per method needs a new frame. This avoids
 * COMPUTE_FRAMES, which would need to load classes while they are being defined.
 */
final class ClassInstrumenter {

    private ClassInstrumenter() {}

    static byte[] instrument(byte[] bytes, UserClasses userClasses, boolean count) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode cn = new ClassNode();
        reader.accept(cn, ClassReader.EXPAND_FRAMES);
        if (cn.version < Opcodes.V1_7 || (cn.access & Opcodes.ACC_INTERFACE) != 0 && cn.methods.isEmpty()) {
            return null;
        }
        for (MethodNode mn : cn.methods) {
            if ((mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE | Opcodes.ACC_BRIDGE)) != 0) continue;
            if ((mn.access & Opcodes.ACC_SYNTHETIC) != 0 && !mn.name.startsWith("lambda$")) continue;
            if (mn.instructions.size() == 0) continue;
            if (count) Counter.instrument(mn);
            else new MethodInstrumenter(cn.name, mn, userClasses).instrument();
        }
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }
}

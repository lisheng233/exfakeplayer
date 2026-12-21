package com.lisheng.exfakeplayer.asm;

import com.lisheng.exfakeplayer.server.tick.TickControl;
import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 改写 {@code net.minecraft.server.MinecraftServer}：
 * <ul>
 *   <li>{@code updateTimeLightAndEntities}（MCP）/ {@code func_71190_q}（SRG）头部插入
 *       {@code if (!TickControl.allowTickChildren()) return;}；</li>
 *   <li>{@code run()} 中把 {@code Thread.sleep(J)V} 调用替换为 {@code TickControl.sleep(J)V}，
 *       把 50L 周期常量替换为 {@code TickControl.tickPeriodMs()}。</li>
 * </ul>
 */
public final class MinecraftServerTransformer implements IClassTransformer {

    private static final String TARGET_CLASS = "net/minecraft/server/MinecraftServer";
    private static final String TICK_CONTROL = "com/lisheng/exfakeplayer/server/tick/TickControl";

    @Override
    public byte[] transform(String name, String transformedName, byte[] basicClass) {
        if (basicClass == null) {
            return null;
        }
        if (!TARGET_CLASS.equals(name) && !TARGET_CLASS.equals(transformedName)) {
            return basicClass;
        }
        try {
            ClassReader reader = new ClassReader(basicClass);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            ClassVisitor visitor = new ClassVisitor(Opcodes.ASM5, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String methodName, String desc,
                                                 String signature, String[] exceptions) {
                    MethodVisitor mv = super.visitMethod(access, methodName, desc, signature, exceptions);
                    if (mv == null) {
                        return null;
                    }
                    if ("updateTimeLightAndEntities".equals(methodName) || "func_71190_q".equals(methodName)) {
                        return new MethodVisitor(Opcodes.ASM5, mv) {
                            @Override
                            public void visitCode() {
                                super.visitCode();
                                Label continueLabel = new Label();
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, TICK_CONTROL,
                                        "allowTickChildren", "()Z", false);
                                super.visitJumpInsn(Opcodes.IFEQ, continueLabel);
                                super.visitInsn(Opcodes.RETURN);
                                super.visitLabel(continueLabel);
                                super.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                            }
                        };
                    }
                    if ("run".equals(methodName)) {
                        return new MethodVisitor(Opcodes.ASM5, mv) {
                            @Override
                            public void visitLdcInsn(Object value) {
                                if (value instanceof Long && ((Long) value).longValue() == 50L) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, TICK_CONTROL,
                                            "tickPeriodMs", "()J", false);
                                    return;
                                }
                                super.visitLdcInsn(value);
                            }

                            @Override
                            public void visitMethodInsn(int opcode, String owner, String nameArg, String descArg,
                                                        boolean itf) {
                                if (opcode == Opcodes.INVOKESTATIC && "java/lang/Thread".equals(owner)
                                        && "sleep".equals(nameArg) && "(J)V".equals(descArg)) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, TICK_CONTROL,
                                            "sleep", "(J)V", false);
                                    return;
                                }
                                super.visitMethodInsn(opcode, owner, nameArg, descArg, itf);
                            }
                        };
                    }
                    return mv;
                }
            };
            reader.accept(visitor, 0);
            return writer.toByteArray();
        } catch (Throwable t) {
            System.err.println("[exfakeplayer] MinecraftServerTransformer failed: " + t);
            t.printStackTrace();
            return basicClass;
        }
    }
}

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

public final class LrPatchChecks {
    private static final String CLIENT = "me/xjqsh/lrtactical/client/ClientEventsHandler";
    private static final String LEGACY = "com/tacz/guns/client/event/FirstPersonRenderEvent";
    private static final String HAND = "cn/sh1rocu/simplebedrockmodel/api/event/RenderHandEvent";
    private static final String EVENT = "net/fabricmc/fabric/api/event/Event";

    public static void main(String[] args) throws Exception {
        checkFuse();
        checkAnnotations();
        checkHandOwnership();
        checkMouseRelease();
        checkAnimationMolang();
        checkEntityDataFixers();
        checkM67();
        System.out.println(
                "LR fixtures PASS: zero/negative fuse; client handlers; sole SBM hand;"
                        + " animation molang; entity build(); mouse release guard; m67 tuning;"
                        + " drift guards");
    }

    private static byte[] invoke(String method, byte[] input) throws Exception {
        Method patch = PatchLrTactical.class.getDeclaredMethod(method, byte[].class);
        patch.setAccessible(true);
        try {
            return (byte[]) patch.invoke(null, input);
        } catch (InvocationTargetException error) {
            if (error.getCause() instanceof RuntimeException cause) throw cause;
            throw error;
        }
    }

    private static void reject(String method, byte[] input) throws Exception {
        try {
            invoke(method, input);
            throw new AssertionError("upstream drift accepted: " + method);
        } catch (IllegalStateException expected) {
        }
    }

    private static ClassNode type(String name) {
        ClassNode type = new ClassNode();
        type.version = Opcodes.V21;
        type.access = Opcodes.ACC_PUBLIC;
        type.name = name;
        type.superName = "java/lang/Object";
        return type;
    }

    private static byte[] bytes(ClassNode type) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static void checkFuse() throws Exception {
        ClassNode type = type("FuseFixture");
        type.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "life", "I", null, null));
        MethodNode constructor = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        constructor.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        constructor.instructions.add(new InsnNode(Opcodes.RETURN));
        type.methods.add(constructor);
        MethodNode get = new MethodNode(Opcodes.ACC_PUBLIC, "getLife", "()I", null, null);
        get.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        get.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, "life", "I"));
        get.instructions.add(new InsnNode(Opcodes.IRETURN));
        type.methods.add(get);
        MethodNode tick = new MethodNode(Opcodes.ACC_PUBLIC, "tick", "()Z", null, null);
        LabelNode noExplosion = new LabelNode();
        tick.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        tick.instructions.add(
                new MethodInsnNode(Opcodes.INVOKEVIRTUAL, type.name, "getLife", "()I", false));
        tick.instructions.add(new JumpInsnNode(Opcodes.IFLE, noExplosion));
        tick.instructions.add(new InsnNode(Opcodes.ICONST_1));
        tick.instructions.add(new InsnNode(Opcodes.IRETURN));
        tick.instructions.add(noExplosion);
        tick.instructions.add(new InsnNode(Opcodes.ICONST_0));
        tick.instructions.add(new InsnNode(Opcodes.IRETURN));
        type.methods.add(tick);
        byte[] original = bytes(type);
        byte[] transformed = invoke("fuseZeroExplodes", original);
        Class<?> fixture =
                new ClassLoader() {
                    Class<?> load() {
                        return defineClass("FuseFixture", transformed, 0, transformed.length);
                    }
                }.load();
        Object entity = fixture.getDeclaredConstructor().newInstance();
        for (int life : new int[] {-1, 0, 1, 50}) {
            fixture.getField("life").setInt(entity, life);
            if (!fixture.getMethod("tick").invoke(entity).equals(life >= 0))
                throw new AssertionError("fuse life=" + life);
        }
        reject("fuseZeroExplodes", transformed);
        type.methods.remove(tick);
        reject("fuseZeroExplodes", bytes(type));
        type.methods.add(tick);
        MethodNode duplicate = new MethodNode(Opcodes.ACC_PUBLIC, "otherTick", "()Z", null, null);
        tick.accept(duplicate);
        duplicate.name = "otherTick";
        type.methods.add(duplicate);
        reject("fuseZeroExplodes", bytes(type));
    }

    private static void checkMouseRelease() throws Exception {
        ClassNode type = type("MouseFixture");
        MethodNode onMousePre =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onMousePre", "(II)Z", null, null);
        // Upstream shape: four returns; presses keep the native verdict, releases pass through.
        LabelNode native1 = new LabelNode();
        LabelNode native2 = new LabelNode();
        LabelNode press = new LabelNode();
        onMousePre.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        onMousePre.instructions.add(new JumpInsnNode(Opcodes.IFNE, native1));
        onMousePre.instructions.add(new InsnNode(Opcodes.ICONST_1));
        onMousePre.instructions.add(new InsnNode(Opcodes.IRETURN));
        onMousePre.instructions.add(native1);
        onMousePre.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        onMousePre.instructions.add(new InsnNode(Opcodes.ICONST_1));
        onMousePre.instructions.add(new JumpInsnNode(Opcodes.IF_ICMPNE, native2));
        onMousePre.instructions.add(new InsnNode(Opcodes.ICONST_1));
        onMousePre.instructions.add(new InsnNode(Opcodes.IRETURN));
        onMousePre.instructions.add(native2);
        onMousePre.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        onMousePre.instructions.add(new JumpInsnNode(Opcodes.IFNE, press));
        onMousePre.instructions.add(new InsnNode(Opcodes.ICONST_0));
        onMousePre.instructions.add(new InsnNode(Opcodes.IRETURN));
        onMousePre.instructions.add(press);
        onMousePre.instructions.add(new InsnNode(Opcodes.ICONST_1));
        onMousePre.instructions.add(new InsnNode(Opcodes.IRETURN));
        type.methods.add(onMousePre);
        byte[] transformed = invoke("passMouseRelease", bytes(type));
        Class<?> fixture =
                new ClassLoader() {
                    Class<?> load() {
                        return defineClass("MouseFixture", transformed, 0, transformed.length);
                    }
                }.load();
        Method call = fixture.getMethod("onMousePre", int.class, int.class);
        if (!call.invoke(null, 0, 1).equals(Boolean.TRUE))
            throw new AssertionError("first-site press must keep the native verdict");
        if (!call.invoke(null, 1, 0).equals(Boolean.FALSE))
            throw new AssertionError("second-site release must pass through");
        if (!call.invoke(null, 5, 7).equals(Boolean.TRUE))
            throw new AssertionError("tail press must keep the native verdict");
        if (!call.invoke(null, 5, 0).equals(Boolean.FALSE))
            throw new AssertionError("tail release must pass through");
        reject("passMouseRelease", transformed);
        type.methods.remove(onMousePre);
        reject("passMouseRelease", bytes(type));
    }

    private static void checkEntityDataFixers() throws Exception {
        String builder = "net/minecraft/class_1299$class_1300";
        String withId = "(Ljava/lang/String;)Lnet/minecraft/class_1299;";
        String withoutId = "()Lnet/minecraft/class_1299;";
        ClassNode type = type("EntityFixture");
        MethodNode register =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "register", "()V", null, null);
        register.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        register.instructions.add(new LdcInsnNode("grenade_entity"));
        register.instructions.add(
                new MethodInsnNode(Opcodes.INVOKEVIRTUAL, builder, "method_5905", withId, false));
        register.instructions.add(new InsnNode(Opcodes.RETURN));
        type.methods.add(register);
        byte[] transformed = invoke("fixEntityDataFixers", bytes(type));
        ClassNode result = new ClassNode();
        new ClassReader(transformed).accept(result, 0);
        int withIdCalls = 0;
        int withoutIdCalls = 0;
        int idLoads = 0;
        for (MethodNode method : result.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(builder)) {
                    if (call.name.equals("method_5905") && call.desc.equals(withId)) withIdCalls++;
                    if (call.name.equals("build") && call.desc.equals(withoutId)) withoutIdCalls++;
                }
                if (insn instanceof LdcInsnNode ldc && "grenade_entity".equals(ldc.cst)) idLoads++;
            }
        }
        if (withIdCalls != 0 || withoutIdCalls != 1 || idLoads != 0)
            throw new AssertionError("entity build() rewrite");
        if (invoke("fixEntityDataFixers", transformed) != null)
            throw new AssertionError("patched entity changed");
        type.methods.remove(register);
        if (invoke("fixEntityDataFixers", bytes(type)) != null)
            throw new AssertionError("clean class changed");
    }

    private static void checkM67() throws Exception {
        String upstream =
                "{\"prepare_time\": 16, \"life_time\": 75," + " \"radius\": 5.5, \"damage\": 28.0}";
        Method replace =
                PatchLrTactical.class.getDeclaredMethod(
                        "replaceOnce", byte[].class, String.class, String.class);
        replace.setAccessible(true);
        byte[] data = upstream.getBytes(StandardCharsets.UTF_8);
        for (String[] pair :
                new String[][] {
                    {"\"damage\": 28.0", "\"damage\": 70.0"},
                    {"\"prepare_time\": 16", "\"prepare_time\": 8"},
                    {"\"life_time\": 75", "\"life_time\": 60"},
                    {"\"radius\": 5.5", "\"radius\": 8.0"}
                }) data = (byte[]) replace.invoke(null, data, pair[0], pair[1]);
        if (!new String(data, StandardCharsets.UTF_8)
                .equals(
                        "{\"prepare_time\": 8, \"life_time\": 60,"
                                + " \"radius\": 8.0, \"damage\": 70.0}"))
            throw new AssertionError("m67 tuning patch");
        for (String text : new String[] {"{}", "\"life_time\": 75, \"life_time\": 75"}) {
            try {
                replace.invoke(
                        null,
                        text.getBytes(StandardCharsets.UTF_8),
                        "\"life_time\": 75",
                        "\"life_time\": 60");
                throw new AssertionError("missing or ambiguous m67 value accepted");
            } catch (InvocationTargetException expected) {
                if (!(expected.getCause() instanceof IllegalStateException)) throw expected;
            }
        }
        for (String[] drift :
                new String[][] {
                    {"\"prepare_time\": 16", "{\"prepare_time\": 160}"},
                    {"\"life_time\": 75", "{\"life_time\": 750}"},
                    {"\"radius\": 5.5", "{\"radius\": 5.55}"},
                    {"\"damage\": 28.0", "{\"damage\": 28.00}"}
                }) {
            try {
                replace.invoke(
                        null,
                        drift[1].getBytes(StandardCharsets.UTF_8),
                        drift[0],
                        "\"replaced\": 0");
                throw new AssertionError("prefixed m67 number accepted: " + drift[1]);
            } catch (InvocationTargetException expected) {
                if (!(expected.getCause() instanceof IllegalStateException)) throw expected;
            }
        }
    }

    private static void checkAnimationMolang() throws Exception {
        byte[] broken = "{\"post\": [4.69, 0, \"0-\"]}".getBytes(StandardCharsets.UTF_8);
        byte[] fixed = invoke("fixAnimationMolang", broken);
        if (!new String(fixed, StandardCharsets.UTF_8).equals("{\"post\": [4.69, 0, 0]}"))
            throw new AssertionError("animation molang fix");
        if (invoke("fixAnimationMolang", fixed) != null)
            throw new AssertionError("fixed animation changed");
        if (invoke("fixAnimationMolang", "{}".getBytes(StandardCharsets.UTF_8)) != null)
            throw new AssertionError("clean animation changed");
    }

    private static MethodNode empty(String name, String descriptor) {
        MethodNode method =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, descriptor, null, null);
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        return method;
    }

    private static boolean client(MethodNode method) {
        if (method.visibleAnnotations == null) return false;
        for (AnnotationNode annotation : method.visibleAnnotations) {
            if (annotation.desc.equals("Lnet/fabricmc/api/Environment;")) {
                String[] value = (String[]) annotation.values.get(1);
                return value[1].equals("CLIENT");
            }
        }
        return false;
    }

    private static void checkAnnotations() throws Exception {
        ClassNode type = type("PacketFixture");
        type.methods.add(
                empty(
                        "handle",
                        "(Lnet/fabricmc/fabric/api/client/networking/v1/ClientPlayNetworking$Context;)V"));
        type.methods.add(empty("lambda$handle$0", "()V"));
        type.methods.add(empty("registerCommon", "()V"));
        type.methods.add(empty("lambda$registerCommon$0", "()V"));
        byte[] transformed = invoke("patch", bytes(type));
        ClassNode result = new ClassNode();
        new ClassReader(transformed).accept(result, 0);
        for (MethodNode method : result.methods) {
            if (client(method)
                    != (method.name.equals("handle") || method.name.equals("lambda$handle$0")))
                throw new AssertionError("client annotation: " + method.name);
        }
        if (invoke("patch", transformed) != null)
            throw new AssertionError("existing annotations changed");
        type.methods.removeFirst();
        if (invoke("patch", bytes(type)) != null)
            throw new AssertionError("server-only packet changed");
    }

    private static void callback(MethodNode method, String owner) {
        method.instructions.add(
                new FieldInsnNode(Opcodes.GETSTATIC, HAND, "EVENT", "L" + EVENT + ";"));
        Handle bootstrap =
                new Handle(
                        Opcodes.H_INVOKESTATIC,
                        "java/lang/invoke/LambdaMetafactory",
                        "metafactory",
                        "()Ljava/lang/invoke/CallSite;",
                        false);
        Handle handler =
                new Handle(
                        Opcodes.H_INVOKESTATIC, owner, "onRenderHand", "(L" + HAND + ";)V", false);
        method.instructions.add(
                new InvokeDynamicInsnNode(
                        "accept",
                        "()Ljava/lang/Object;",
                        bootstrap,
                        Type.getMethodType("(Ljava/lang/Object;)V"),
                        handler));
        method.instructions.add(
                new MethodInsnNode(
                        Opcodes.INVOKEVIRTUAL, EVENT, "register", "(Ljava/lang/Object;)V", false));
    }

    private static byte[] hands(int legacy, int own, int camera, String descriptor) {
        ClassNode type = type(CLIENT);
        MethodNode method =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "registerRenderEvents",
                        descriptor,
                        null,
                        null);
        for (int i = 0; i < legacy; i++) callback(method, LEGACY);
        for (int i = 0; i < own; i++) callback(method, CLIENT);
        for (int i = 0; i < camera; i++) {
            method.instructions.add(
                    new FieldInsnNode(
                            Opcodes.GETSTATIC,
                            "cn/sh1rocu/simplebedrockmodel/api/event/ViewportEvent",
                            "CAMERA",
                            "Ljava/lang/Object;"));
            method.instructions.add(new InsnNode(Opcodes.POP));
        }
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        type.methods.add(method);
        return bytes(type);
    }

    private static void checkHandOwnership() throws Exception {
        byte[] transformed = invoke("removeLegacyHandRenderer", hands(1, 1, 1, "()V"));
        ClassNode result = new ClassNode();
        new ClassReader(transformed).accept(result, 0);
        int own = 0, camera = 0;
        for (var insn : result.methods.getFirst().instructions) {
            if (insn instanceof FieldInsnNode field && field.name.equals("CAMERA")) camera++;
            if (insn instanceof InvokeDynamicInsnNode callback) {
                for (Object argument : callback.bsmArgs) {
                    if (argument instanceof Handle handler) {
                        if (handler.getOwner().equals(LEGACY))
                            throw new AssertionError("legacy renderer remains");
                        if (handler.getOwner().equals(CLIENT)) own++;
                    }
                }
            }
        }
        if (own != 1 || camera != 1) throw new AssertionError("LR camera/offhand callback removed");
        reject("removeLegacyHandRenderer", transformed);
        for (int[] count : new int[][] {{0, 1, 1}, {2, 1, 1}, {1, 0, 1}, {1, 1, 0}, {1, 2, 1}})
            reject("removeLegacyHandRenderer", hands(count[0], count[1], count[2], "()V"));
        reject("removeLegacyHandRenderer", hands(1, 1, 1, "(I)V"));
    }
}

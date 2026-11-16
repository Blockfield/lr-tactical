import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Правки апстрима lrtactical 0.4.1-fabric. Условие возврата для всех -- апстрим починит у себя.
 *
 * <p>1. Мод не грузится на выделенном сервере: NetworkHandler.registerCommon трогает статику
 * S2C-пакетов, у которых handle(..., ClientPlayNetworking.Context) в теле ссылается на LocalPlayer
 * -- верификатор пытается его загрузить и падает. Метод помечается @Environment(CLIENT), и Fabric
 * Loader сам вырезает его на сервере.
 *
 * <p>2. ThrowableItemEntity.tick подрывает гранату по условию `tickCount >= life && life > 0`.
 * Передержанная в руке граната прилетает из onUseTick с life == 0 и не взрывается никогда -- ifle
 * меняется на iflt. Отрицательный life (C4, life_time = -1) по-прежнему вечный.
 *
 * <p>3. Урон m67 против кита: 28 не пробивает 22 брони + 11 вязкости даже в упор.
 *
 * <p>4. SBM владеет hand animation instance. Старый callback TACZ рисует второй cached stack и
 * независимо переинициализирует его машину; камеру LR и запрет второй руки сохраняем.
 *
 * <p>5. Blockbench-экспорт пишет 0 строкой "0-" в векторах keyframe (бита, melee_3); GeckoLib не
 * парсит выражение и роняет анимацию при каждой загрузке клиента.
 *
 * <p>6. Сущности регистрируются через EntityType.Builder.build(String): ванильный DataFixer-lookup
 * пишет ERROR "No data fixer registered" на каждый модовый id (результат lookup всё равно
 * выбрасывается). 6 вызовов build(String) переписаны в build() без id -- Fabric
 * EntityTypeBuilderMixin.allowNullId при null пропускает lookup, а настоящий id типу выдаёт реестр.
 * Условие возврата -- апстрим перейдёт на build() без id или noSave для всех сущностей.
 *
 * <p>7. LrInputRouter.onMousePre swallow releases: press on a gun, release on a knife, shield or
 * consumable never reaches vanilla KeyMappings, so the next drawn gun re-scopes itself (TaCZ
 * hold-to-aim). Every IRETURN of onMousePre returns false when action is GLFW_RELEASE; LR has
 * already updated its own held flags, so the release always reaches vanilla. Revert condition:
 * upstream stops swallowing releases.
 *
 * <p>8. M67 kit tuning (owner 2026-11-16): fuse `life_time` 75 -> 60 (3.0 s), release gate
 * `prepare_time` 16 -> 8, `explode.radius` 5.5 -> 8.0, damage stays 70. Revert condition: upstream
 * ships these values itself.
 */
public final class PatchLrTactical {

    private static final String CLIENT_API = "net/fabricmc/fabric/api/client/";
    private static final String ENTITY_BUILDER = "net/minecraft/class_1299$class_1300";
    private static final String M67_INDEX = "data/lrtactical/index/throwable/m67.json";
    private static final String THROWABLE_ENTITY =
            "me/xjqsh/lrtactical/entity/ThrowableItemEntity.class";
    private static final String CLIENT_EVENTS = "me/xjqsh/lrtactical/client/ClientEventsHandler";
    private static final String INPUT_ROUTER = "me/xjqsh/lrtactical/client/input/LrInputRouter";
    private static final String HAND_EVENT =
            "cn/sh1rocu/simplebedrockmodel/api/event/RenderHandEvent";
    private static final String LEGACY_HAND = "com/tacz/guns/client/event/FirstPersonRenderEvent";

    public static void main(String[] args) throws IOException {
        if (args.length == 2 && args[0].equals("--self-test")) {
            checkHandOwnership(Path.of(args[1]));
            return;
        }
        Path in = Path.of(args[0]), out = Path.of(args[1]);
        byte[] handRenderer;
        try (ZipFile zip = new ZipFile(in.toFile())) {
            ZipEntry entry = zip.getEntry(CLIENT_EVENTS + ".class");
            if (entry == null) throw new IllegalStateException("missing ClientEventsHandler");
            handRenderer = removeLegacyHandRenderer(zip.getInputStream(entry).readAllBytes());
        }
        int patched = 0;
        int handPatched = 0;
        int releasePatched = 0;
        int animationPatched = 0;
        int entityPatched = 0;
        int m67Patched = 0;

        try (ZipFile zip = new ZipFile(in.toFile());
                ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(out))) {
            for (ZipEntry e : Collections.list(zip.entries())) {
                byte[] data = zip.getInputStream(e).readAllBytes();
                if (e.getName().equals(M67_INDEX)) {
                    data = replaceOnce(data, "\"damage\": 28.0", "\"damage\": 70.0");
                    data = replaceOnce(data, "\"prepare_time\": 16", "\"prepare_time\": 8");
                    data = replaceOnce(data, "\"life_time\": 75", "\"life_time\": 60");
                    data = replaceOnce(data, "\"radius\": 5.5", "\"radius\": 8.0");
                    m67Patched++;
                } else if (e.getName().endsWith(".animation.json")) {
                    byte[] fixed = fixAnimationMolang(data);
                    if (fixed != null) {
                        data = fixed;
                        animationPatched++;
                    }
                } else if (e.getName().equals(THROWABLE_ENTITY)) {
                    data = fuseZeroExplodes(data);
                } else if (e.getName().equals(CLIENT_EVENTS + ".class")) {
                    data = handRenderer;
                    handPatched++;
                } else if (e.getName().equals(INPUT_ROUTER + ".class")) {
                    data = passMouseRelease(data);
                    releasePatched++;
                } else if (e.getName().endsWith(".class")) {
                    byte[] fixed = patch(data);
                    if (fixed != null) {
                        data = fixed;
                        patched++;
                    }
                    byte[] nofixer = fixEntityDataFixers(data);
                    if (nofixer != null) {
                        data = nofixer;
                        entityPatched++;
                    }
                }
                ZipEntry copy = new ZipEntry(e.getName());
                copy.setTime(e.getTime());
                zos.putNextEntry(copy);
                zos.write(data);
                zos.closeEntry();
            }
        }
        System.out.println(patched + " классов помечено @Environment(CLIENT) -> " + out);
        if (patched == 0)
            throw new IllegalStateException(
                    "нечего патчить: апстрим изменился, скрипт пора выбросить");
        System.out.println(entityPatched + " классов сущностей переведено на build() без id");
        if (entityPatched != 6)
            throw new IllegalStateException(
                    "ожидалось 6 build(String) сущностей (Grenade, Sticky, Smoke, Stun,"
                            + " EffectCloud, sp.SpEffectCloud), переписано "
                            + entityPatched);
        if (handPatched != 1)
            throw new IllegalStateException(
                    "ожидался один ClientEventsHandler, найдено " + handPatched);
        if (releasePatched != 1)
            throw new IllegalStateException(
                    "expected one LrInputRouter release guard, patched " + releasePatched);
        if (animationPatched != 1)
            throw new IllegalStateException(
                    "ожидалась одна анимация со строкой \"0-\", найдено " + animationPatched);
        if (m67Patched != 1)
            throw new IllegalStateException("ожидался один m67.json, найдено " + m67Patched);
    }

    private static byte[] removeLegacyHandRenderer(byte[] data) {
        ClassNode cn = new ClassNode();
        new ClassReader(data).accept(cn, 0);
        int changed = 0;
        int ownCallbacks = 0;
        int cameraCallbacks = 0;
        for (MethodNode method : cn.methods) {
            if (!method.name.equals("registerRenderEvents") || !method.desc.equals("()V")) continue;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof FieldInsnNode field
                        && field.owner.equals(
                                "cn/sh1rocu/simplebedrockmodel/api/event/ViewportEvent")
                        && field.name.equals("CAMERA")) cameraCallbacks++;
                if (!(insn instanceof InvokeDynamicInsnNode callback)) continue;
                for (Object argument : callback.bsmArgs) {
                    if (!(argument instanceof Handle handle)
                            || !handle.getName().equals("onRenderHand")) continue;
                    if (handle.getOwner().equals(CLIENT_EVENTS)) ownCallbacks++;
                    if (!handle.getOwner().equals(LEGACY_HAND)) continue;
                    AbstractInsnNode previous = realPrevious(insn);
                    AbstractInsnNode next = realNext(insn);
                    if (handle.getTag() != Opcodes.H_INVOKESTATIC
                            || !handle.getDesc().equals("(L" + HAND_EVENT + ";)V")
                            || !(previous instanceof FieldInsnNode field)
                            || field.getOpcode() != Opcodes.GETSTATIC
                            || !field.owner.equals(HAND_EVENT)
                            || !field.name.equals("EVENT")
                            || !field.desc.equals("Lnet/fabricmc/fabric/api/event/Event;")
                            || !(next instanceof MethodInsnNode register)
                            || register.getOpcode() != Opcodes.INVOKEVIRTUAL
                            || !register.owner.equals("net/fabricmc/fabric/api/event/Event")
                            || !register.name.equals("register")
                            || !register.desc.equals("(Ljava/lang/Object;)V"))
                        throw new IllegalStateException(
                                "изменился формат legacy hand registration");
                    method.instructions.remove(previous);
                    method.instructions.remove(insn);
                    method.instructions.remove(next);
                    changed++;
                }
            }
        }
        if (changed != 1 || ownCallbacks != 1 || cameraCallbacks != 1)
            throw new IllegalStateException(
                    "hand callbacks: legacy="
                            + changed
                            + ", LR="
                            + ownCallbacks
                            + ", camera="
                            + cameraCallbacks);
        ClassWriter writer = new ClassWriter(0);
        cn.accept(writer);
        return writer.toByteArray();
    }

    private static AbstractInsnNode realPrevious(AbstractInsnNode insn) {
        do {
            insn = insn.getPrevious();
        } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }

    private static AbstractInsnNode realNext(AbstractInsnNode insn) {
        do {
            insn = insn.getNext();
        } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }

    private static void checkHandOwnership(Path upstream) throws IOException {
        byte[] original;
        try (ZipFile zip = new ZipFile(upstream.toFile())) {
            original = zip.getInputStream(zip.getEntry(CLIENT_EVENTS + ".class")).readAllBytes();
        }
        byte[] patched = removeLegacyHandRenderer(original);
        ClassNode cn = new ClassNode();
        new ClassReader(patched).accept(cn, 0);
        int legacy = 0, own = 0, camera = 0;
        for (MethodNode method : cn.methods) {
            if (!method.name.equals("registerRenderEvents")) continue;
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof FieldInsnNode field && field.name.equals("CAMERA")) camera++;
                if (!(insn instanceof InvokeDynamicInsnNode callback)) continue;
                for (Object argument : callback.bsmArgs) {
                    if (!(argument instanceof Handle handle)
                            || !handle.getName().equals("onRenderHand")) continue;
                    if (handle.getOwner().equals(LEGACY_HAND)) legacy++;
                    if (handle.getOwner().equals(CLIENT_EVENTS)) own++;
                }
            }
        }
        if (legacy != 0 || own != 1 || camera != 1)
            throw new AssertionError("legacy renderer removed without preserving LR callbacks");
        try {
            removeLegacyHandRenderer(patched);
            throw new AssertionError("already patched registration was accepted");
        } catch (IllegalStateException expected) {
        }
        new ClassReader(original).accept(cn = new ClassNode(), 0);
        for (MethodNode method : cn.methods) {
            if (method.name.equals("registerRenderEvents")) method.desc = "(I)V";
        }
        ClassWriter writer = new ClassWriter(0);
        cn.accept(writer);
        try {
            removeLegacyHandRenderer(writer.toByteArray());
            throw new AssertionError("changed registration signature was accepted");
        } catch (IllegalStateException expected) {
        }
        System.out.println(
                "Hand ownership PASS: SBM only; LR camera/offhand preserved; drift rejected");
    }

    private static byte[] replaceOnce(byte[] data, String from, String to) {
        String text = new String(data, StandardCharsets.UTF_8);
        int match = text.indexOf(from);
        if (match < 0 || text.indexOf(from, match + from.length()) >= 0)
            throw new IllegalStateException("ожидалась одна замена: " + from);
        int end = match + from.length();
        if (end < text.length()) {
            char next = text.charAt(end);
            if ((next >= '0' && next <= '9') || next == '.')
                throw new IllegalStateException("число шире шаблона, апстрим изменился: " + from);
        }
        return text.replace(from, to).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * @return исправленные байты анимации или null, если чинить нечего.
     */
    private static byte[] fixAnimationMolang(byte[] data) {
        String text = new String(data, StandardCharsets.UTF_8);
        if (!text.contains("\"0-\"")) return null;
        return text.replace("\"0-\"", "0").getBytes(StandardCharsets.UTF_8);
    }

    /**
     * onMousePre(II)Z: every return reports false when the second argument is GLFW_RELEASE (0). LR
     * has already updated its own held flags by RETURN time, so the release always reaches vanilla
     * KeyMappings; presses keep their native verdict. Exactly four IRETURN sites are expected
     * (upstream shape); an already guarded method or a missing onMousePre rejects the build.
     */
    private static byte[] passMouseRelease(byte[] data) {
        ClassNode cn = new ClassNode();
        new ClassReader(data).accept(cn, 0);
        int guarded = 0;
        for (MethodNode m : cn.methods) {
            if (!m.name.equals("onMousePre")
                    || !m.desc.equals("(II)Z")
                    || (m.access & Opcodes.ACC_STATIC) == 0) continue;
            for (AbstractInsnNode insn : m.instructions.toArray()) {
                if (insn.getOpcode() != Opcodes.IRETURN) continue;
                AbstractInsnNode value = realPrevious(insn);
                AbstractInsnNode before = value == null ? null : realPrevious(value);
                if (value instanceof InsnNode zero
                        && zero.getOpcode() == Opcodes.ICONST_0
                        && before instanceof InsnNode pop
                        && pop.getOpcode() == Opcodes.POP)
                    throw new IllegalStateException("onMousePre already passes releases");
                LabelNode keep = new LabelNode();
                InsnList guard = new InsnList();
                guard.add(new VarInsnNode(Opcodes.ILOAD, 1));
                guard.add(new JumpInsnNode(Opcodes.IFNE, keep));
                guard.add(new InsnNode(Opcodes.POP));
                guard.add(new InsnNode(Opcodes.ICONST_0));
                guard.add(keep);
                m.instructions.insertBefore(insn, guard);
                guarded++;
            }
        }
        if (guarded != 4)
            throw new IllegalStateException(
                    "expected four onMousePre returns to guard, found " + guarded);

        // The guard inserts jumps, so frames are recomputed; onMousePre merges only ints and
        // one ItemStack local, never two different reference types, so no classpath is needed.
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cn.accept(writer);
        return writer.toByteArray();
    }

    /** tick(): `life > 0` -> `life >= 0`, чтобы догоревший в руке запал (life == 0) сработал. */
    private static byte[] fuseZeroExplodes(byte[] data) {
        ClassNode cn = new ClassNode();
        new ClassReader(data).accept(cn, 0);

        int changed = 0;
        for (MethodNode m : cn.methods) {
            AbstractInsnNode prev = null;
            for (AbstractInsnNode insn : m.instructions) {
                boolean afterGetLife =
                        prev instanceof MethodInsnNode
                                && ((MethodInsnNode) prev).name.equals("getLife");
                if (afterGetLife && insn.getOpcode() == Opcodes.IFLE) {
                    ((JumpInsnNode) insn).setOpcode(Opcodes.IFLT);
                    changed++;
                }
                if (insn.getOpcode() >= 0) prev = insn;
            }
        }
        if (changed != 1)
            throw new IllegalStateException("ожидалась одна проверка life > 0, найдено " + changed);

        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    /**
     * build(String) -> build(): ванильный DataFixer-lookup в build(String) пишет ERROR "No data
     * fixer registered" на каждый модовый id, а результат lookup всё равно выбрасывается. Пара `LDC
     * id; INVOKEVIRTUAL build(String)` заменяется на один `INVOKEVIRTUAL build()` без id -- при
     * null Fabric EntityTypeBuilderMixin.allowNullId пропускает lookup, настоящий id типу выдаёт
     * реестр. Вызовов в классе ожидается ровно один (static-инициализатор TYPE); отсутствие
     * совпадений -- null (класс не сущность), как у остальных шагов.
     */
    private static byte[] fixEntityDataFixers(byte[] data) {
        ClassNode cn = new ClassNode();
        new ClassReader(data).accept(cn, 0);

        boolean changed = false;
        for (MethodNode m : cn.methods) {
            for (AbstractInsnNode insn : m.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode call)
                        || call.getOpcode() != Opcodes.INVOKEVIRTUAL
                        || !call.owner.equals(ENTITY_BUILDER)
                        || !call.name.equals("method_5905")
                        || !call.desc.equals("(Ljava/lang/String;)Lnet/minecraft/class_1299;"))
                    continue;
                AbstractInsnNode prev = realPrevious(insn);
                if (!(prev instanceof LdcInsnNode ldc) || !(ldc.cst instanceof String))
                    throw new IllegalStateException(
                            "build(String) сущности без LDC id перед ним: " + cn.name);
                m.instructions.remove(prev);
                m.instructions.set(
                        call,
                        new MethodInsnNode(
                                Opcodes.INVOKEVIRTUAL,
                                ENTITY_BUILDER,
                                "build",
                                "()Lnet/minecraft/class_1299;",
                                false));
                if (changed)
                    throw new IllegalStateException("два build(String) в одном классе: " + cn.name);
                changed = true;
            }
        }
        if (!changed) return null;

        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    /**
     * @return новые байты класса или null, если класс трогать не надо.
     */
    private static byte[] patch(byte[] data) {
        ClassNode cn = new ClassNode();
        new ClassReader(data).accept(cn, 0);

        // Клиентские обработчики: у них Context из клиентского пакета прямо в дескрипторе.
        Set<String> clientMethods = new HashSet<>();
        for (MethodNode m : cn.methods) {
            if (m.desc.contains(CLIENT_API)) clientMethods.add(m.name);
        }
        if (clientMethods.isEmpty()) return null;

        boolean changed = false;
        for (MethodNode m : cn.methods) {
            boolean client = clientMethods.contains(m.name);
            // Синтетика лямбд обработчика зовётся только из него самого.
            for (String h : clientMethods) {
                if (m.name.startsWith("lambda$" + h + "$")) client = true;
            }
            if (!client || hasEnvironment(m)) continue;

            if (m.visibleAnnotations == null) m.visibleAnnotations = new ArrayList<>();
            AnnotationNode a = new AnnotationNode("Lnet/fabricmc/api/Environment;");
            a.visit("value", new String[] {"Lnet/fabricmc/api/EnvType;", "CLIENT"});
            m.visibleAnnotations.add(a);
            changed = true;
        }
        if (!changed) return null;

        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static boolean hasEnvironment(MethodNode m) {
        if (m.visibleAnnotations == null) return false;
        for (AnnotationNode a : m.visibleAnnotations) {
            if (a.desc.equals("Lnet/fabricmc/api/Environment;")) return true;
        }
        return false;
    }
}

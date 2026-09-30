import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Три правки апстрима lrtactical 0.4.1-fabric. Условие возврата для всех -- апстрим починит у себя.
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
 */
public final class PatchLrTactical {

    private static final String CLIENT_API = "net/fabricmc/fabric/api/client/";
    private static final String M67_INDEX = "data/lrtactical/index/throwable/m67.json";
    private static final String THROWABLE_ENTITY =
            "me/xjqsh/lrtactical/entity/ThrowableItemEntity.class";

    public static void main(String[] args) throws IOException {
        Path in = Path.of(args[0]), out = Path.of(args[1]);
        int patched = 0;

        try (ZipFile zip = new ZipFile(in.toFile());
                ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(out))) {
            for (ZipEntry e : Collections.list(zip.entries())) {
                byte[] data = zip.getInputStream(e).readAllBytes();
                if (e.getName().equals(M67_INDEX)) {
                    data = replaceOnce(data, "\"damage\": 28.0", "\"damage\": 70.0");
                } else if (e.getName().equals(THROWABLE_ENTITY)) {
                    data = fuseZeroExplodes(data);
                } else if (e.getName().endsWith(".class")) {
                    byte[] fixed = patch(data);
                    if (fixed != null) {
                        data = fixed;
                        patched++;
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
    }

    private static byte[] replaceOnce(byte[] data, String from, String to) {
        String text = new String(data, StandardCharsets.UTF_8);
        if (!text.contains(from)) throw new IllegalStateException("нечего менять: " + from);
        return text.replace(from, to).getBytes(StandardCharsets.UTF_8);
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

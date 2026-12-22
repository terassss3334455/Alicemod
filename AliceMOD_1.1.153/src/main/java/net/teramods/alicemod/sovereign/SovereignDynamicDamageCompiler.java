package net.teramods.alicemod.sovereign;

import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.teramods.alicemod.AliceMOD;
import net.teramods.alicemod.config.AliceConfig;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Optional ASM compiler for small immutable damage plans. Hidden classes live in this
 * package, are cached by the complete numeric plan, and are bounded to prevent class churn.
 * Java arithmetic is always the fallback and remains the source of truth.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SovereignDynamicDamageCompiler {
    private static final int MAX_CACHE = 64;
    private static final Map<Long, SovereignDamagePlanExecutor> CACHE = new LinkedHashMap<>(16, 0.75F, true);
    private static long generated;
    private static long failures;
    private static long cacheHits;
    private static long evictions;

    private SovereignDynamicDamageCompiler() { }

    public static float apply(float baseDamage, float multiplier, float flatBonus) {
        if (!Float.isFinite(baseDamage) || !Float.isFinite(multiplier) || !Float.isFinite(flatBonus)
                || baseDamage < 0.0F || multiplier < 0.0F) return 0.0F;
        if (!AliceConfig.SOVEREIGN_DYNAMIC_DAMAGE_COMPILER_ENABLED.get())
            return clamp(baseDamage * multiplier + flatBonus);
        SovereignDamagePlanExecutor executor = executor(multiplier, flatBonus);
        if (executor == null) return clamp(baseDamage * multiplier + flatBonus);
        try { return clamp(executor.apply(baseDamage)); }
        catch (Throwable executionFailure) {
            synchronized (CACHE) { failures++; }
            return clamp(baseDamage * multiplier + flatBonus);
        }
    }

    private static SovereignDamagePlanExecutor executor(float multiplier, float flatBonus) {
        long key = (((long) Float.floatToIntBits(multiplier)) << 32)
                ^ (Float.floatToIntBits(flatBonus) & 0xffffffffL);
        synchronized (CACHE) {
            SovereignDamagePlanExecutor cached = CACHE.get(key);
            if (cached != null) { cacheHits++; return cached; }
            try {
                byte[] bytes = generateClassBytes("CompiledDamagePlan" + Long.toUnsignedString(key, 16));
                String expected = "net/teramods/alicemod/sovereign/CompiledDamagePlan" + Long.toUnsignedString(key, 16);
                if (!expected.equals(new ClassReader(bytes).getClassName())) throw new IllegalStateException("generated class name mismatch");
                MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(SovereignDamagePlanExecutor.class, MethodHandles.lookup());
                Class<?> generatedClass = lookup.defineHiddenClass(bytes, true, MethodHandles.Lookup.ClassOption.NESTMATE).lookupClass();
                Constructor<?> constructor = generatedClass.getDeclaredConstructor(float.class, float.class);
                constructor.setAccessible(true);
                SovereignDamagePlanExecutor instance = (SovereignDamagePlanExecutor) constructor.newInstance(multiplier, flatBonus);
                CACHE.put(key, instance);
                generated++;
                while (CACHE.size() > MAX_CACHE) {
                    Long eldest = CACHE.keySet().iterator().next();
                    CACHE.remove(eldest);
                    evictions++;
                }
                return instance;
            } catch (Throwable failure) {
                failures++;
                return null;
            }
        }
    }

    private static byte[] generateClassBytes(String simpleName) {
        String internalName = "net/teramods/alicemod/sovereign/" + simpleName;
        String interfaceName = "net/teramods/alicemod/sovereign/SovereignDamagePlanExecutor";
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER,
                internalName, null, "java/lang/Object", new String[]{interfaceName});
        writer.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "multiplier", "F", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "flatBonus", "F", null, null).visitEnd();

        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(FF)V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitVarInsn(Opcodes.FLOAD, 1);
        ctor.visitFieldInsn(Opcodes.PUTFIELD, internalName, "multiplier", "F");
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitVarInsn(Opcodes.FLOAD, 2);
        ctor.visitFieldInsn(Opcodes.PUTFIELD, internalName, "flatBonus", "F");
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor apply = writer.visitMethod(Opcodes.ACC_PUBLIC, "apply", "(F)F", null, null);
        apply.visitCode();
        apply.visitVarInsn(Opcodes.FLOAD, 1);
        apply.visitVarInsn(Opcodes.ALOAD, 0);
        apply.visitFieldInsn(Opcodes.GETFIELD, internalName, "multiplier", "F");
        apply.visitInsn(Opcodes.FMUL);
        apply.visitVarInsn(Opcodes.ALOAD, 0);
        apply.visitFieldInsn(Opcodes.GETFIELD, internalName, "flatBonus", "F");
        apply.visitInsn(Opcodes.FADD);
        apply.visitInsn(Opcodes.FRETURN);
        apply.visitMaxs(0, 0);
        apply.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static float clamp(float value) {
        if (!Float.isFinite(value) || value < 0.0F) return 0.0F;
        return Math.min(value, 1.0E12F);
    }

    public static String statusLine() {
        synchronized (CACHE) {
            return "Sovereign ASM damage plans: "
                    + (AliceConfig.SOVEREIGN_DYNAMIC_DAMAGE_COMPILER_ENABLED.get() ? "ON" : "OFF")
                    + " | cached=" + CACHE.size() + "/" + MAX_CACHE + " | generated=" + generated
                    + " | cacheHits=" + cacheHits + " | failures=" + failures + " | evictions=" + evictions;
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        synchronized (CACHE) { CACHE.clear(); }
    }
}

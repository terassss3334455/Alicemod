package net.teramods.alicemod.sovereign;

import com.mojang.logging.LogUtils;
import net.teramods.alicemod.AliceMOD;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.message.Message;
import org.slf4j.Logger;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Throttles only two known high-volume AliceMOD diagnostic message families.
 *
 * This filter is deliberately downstream of all gameplay and protection logic:
 * it does not change whether an impact is blocked or whether a tombstone is
 * committed. It only limits repeated log records and reports the suppressed
 * count periodically. Other WARN/ERROR messages pass through unchanged.
 */
@Mod.EventBusSubscriber(modid = AliceMOD.MODID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SovereignDiagnosticLogThrottle extends AbstractFilter {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final String AEGIS_IMPACT_PREFIX = "Nameless Aegis blocked foreign JAR impact:";
    private static final String TOMBSTONE_PREFIX = "Sovereign instance tombstone committed:";
    private static final long WINDOW_NANOS = TimeUnit.SECONDS.toNanos(30L);
    private static final long WINDOW_SECONDS = 30L;

    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
    private static final SovereignDiagnosticLogThrottle INSTANCE = new SovereignDiagnosticLogThrottle();
    private static final Bucket AEGIS_IMPACT_BUCKET = new Bucket();
    private static final Bucket TOMBSTONE_BUCKET = new Bucket();

    private SovereignDiagnosticLogThrottle() {
        super(Filter.Result.NEUTRAL, Filter.Result.NEUTRAL);
    }

    @SubscribeEvent
    public static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(SovereignDiagnosticLogThrottle::install);
    }

    private static void install() {
        if (INSTALLED.get()) return;
        try {
            LoggerContext context = (LoggerContext) LogManager.getContext(false);
            INSTANCE.start();
            context.addFilter(INSTANCE);
            context.updateLoggers();
            INSTALLED.set(true);
            LOGGER.info("[SOVEREIGN_LOG_THROTTLE] installed; Aegis-impact and instance-tombstone diagnostics are sampled every {} seconds", WINDOW_SECONDS);
        } catch (Throwable failure) {
            // Logging throttling is optional; failure must never prevent the mod or world from loading.
            LOGGER.warn("[SOVEREIGN_LOG_THROTTLE] could not install the diagnostic output filter; protection behavior is unchanged: {}",
                    failure.toString());
        }
    }

    @Override
    public Result filter(LogEvent event) {
        if (event == null) return Result.NEUTRAL;
        Message message = event.getMessage();
        if (message == null) return Result.NEUTRAL;

        // ParameterizedMessage#getFormat() avoids formatting UUIDs, JAR URLs and
        // other arguments for records that will be suppressed.
        String format = message.getFormat();
        if (format == null) return Result.NEUTRAL;

        if (format.startsWith(AEGIS_IMPACT_PREFIX)) {
            return apply(AEGIS_IMPACT_BUCKET, "AegisImpact");
        }
        if (format.startsWith(TOMBSTONE_PREFIX)) {
            return apply(TOMBSTONE_BUCKET, "InstanceTombstone");
        }
        return Result.NEUTRAL;
    }

    private static Result apply(Bucket bucket, String category) {
        long suppressed = bucket.acquire(System.nanoTime());
        if (suppressed < 0L) return Result.DENY;

        if (suppressed > 0L) {
            // This INFO line does not match either throttled prefix, so it passes
            // through the same global filter without recursion.
            LOGGER.info("[SOVEREIGN_LOG_THROTTLE] category={} suppressed={} repeated records in the previous window ({}s); protection decisions were not changed",
                    category, suppressed, WINDOW_SECONDS);
        }
        return Result.NEUTRAL;
    }

    private static final class Bucket {
        private boolean initialized;
        private long lastAcceptedNanos;
        private long suppressed;

        /** Returns -1 when this record should be denied; otherwise returns the prior suppression count. */
        private synchronized long acquire(long nowNanos) {
            if (!initialized || nowNanos - lastAcceptedNanos >= WINDOW_NANOS) {
                initialized = true;
                lastAcceptedNanos = nowNanos;
                long result = suppressed;
                suppressed = 0L;
                return result;
            }
            suppressed++;
            return -1L;
        }
    }
}

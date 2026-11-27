package dev.bstdlss.compat;

import dev.bstdlss.config.BstDlssConfig;
import dev.bstdlss.i18n.I18n;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Runtime Mod Compatibility & Optimization Conflict Detector.
 * - Detects conflicting third-party optimization/shader/rendering mods during startup.
 * - Warns the user clearly right at launch ("use together at your own risk") while
 *   automatically adapting BST DLSS so it still optimizes safely instead of crashing.
 * - Leaves all non-optimization content, tech, magic, worldgen, and UI mods completely
 *   untouched with full compatibility.
 */
public final class ModCompatibilityManager {
    public enum ConflictCategory {
        VULKAN_BACKEND,
        SHADER_MOD,
        CHUNK_RENDER_OPTIMIZER,
        BOOT_AND_CPU_OPTIMIZER
    }

    public static final class DetectedConflict {
        private final String modId;
        private final String displayName;
        private final ConflictCategory category;

        public DetectedConflict(String modId, String displayName, ConflictCategory category) {
            this.modId = modId;
            this.displayName = displayName;
            this.category = category;
        }

        public String getModId() { return modId; }
        public String getDisplayName() { return displayName; }
        public ConflictCategory getCategory() { return category; }
    }

    private static final Map<String, ConflictCategory> KNOWN_OPTIMIZATION_MODS = new HashMap<>();

    static {
        // Vulkan replacement (breaks OpenGL FBO interop if not bypassed)
        KNOWN_OPTIMIZATION_MODS.put("vulkanmod", ConflictCategory.VULKAN_BACKEND);

        // Shaders & GPU Render Pipeline modifiers
        KNOWN_OPTIMIZATION_MODS.put("optifine", ConflictCategory.SHADER_MOD);
        KNOWN_OPTIMIZATION_MODS.put("oculus", ConflictCategory.SHADER_MOD);
        KNOWN_OPTIMIZATION_MODS.put("iris", ConflictCategory.SHADER_MOD);
        KNOWN_OPTIMIZATION_MODS.put("photon", ConflictCategory.SHADER_MOD);

        // Chunk / World Renderer replacements (Sodium/Embeddium forks & GPU/Render optimizers)
        KNOWN_OPTIMIZATION_MODS.put("embeddium", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("rubidium", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("sodium", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("xenon", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("magnesium", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("chlorine", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("nvidium", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("immediatelyfast", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("immediatefast", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("entityculling", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("moreculling", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("betterfpsdist", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("canary", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("radium", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("distanthorizons", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("farsight", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("embeddiumplus", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("rubidium_extra", ConflictCategory.CHUNK_RENDER_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("embeddium_extra", ConflictCategory.CHUNK_RENDER_OPTIMIZER);

        // Boot / Memory / Thread / CPU Optimizers (overlap with FastBoot & CPU boosts)
        KNOWN_OPTIMIZATION_MODS.put("modernfix", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("ferritecore", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("smoothboot", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("lazydfu", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("starlight", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("noisium", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("saturn", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("fastsuite", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("fastload", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("ksyxis", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
        KNOWN_OPTIMIZATION_MODS.put("fpsreducer", ConflictCategory.BOOT_AND_CPU_OPTIMIZER);
    }

    private static volatile boolean scanned = false;
    private static final List<DetectedConflict> DETECTED_CONFLICTS = new ArrayList<>();
    private static volatile String conflictSignature = "";
    private static volatile boolean vulkanModPresent = false;
    private static volatile boolean shaderModPresent = false;
    private static volatile boolean chunkRenderOptimizerPresent = false;
    private static volatile boolean bootOptimizerPresent = false;
    private static volatile boolean modalAcknowledgedThisSession = false;

    private ModCompatibilityManager() {
    }

    /**
     * Scans active Forge ModList and known class markers (e.g. OptiFine) at startup.
     * Safe to invoke even in unit tests without Forge/Minecraft classes present.
     */
    public static synchronized void scanAndWarnAtStartup() {
        if (scanned) return;
        scanned = true;

        Map<String, String> installedMods = collectInstalledModMap();
        analyzeMods(installedMods);

        if (!DETECTED_CONFLICTS.isEmpty()) {
            logStartupWarningBanner();
        } else {
            System.out.println("[BST DLSS] Compatibility Check: Clean Forge environment (0 conflicting optimization mods).");
        }
    }

    /**
     * Evaluates an explicit map of (modId -> displayName). Public for unit testing.
     */
    public static synchronized void analyzeMods(Map<String, String> installedModIdsAndNames) {
        DETECTED_CONFLICTS.clear();
        vulkanModPresent = false;
        shaderModPresent = false;
        chunkRenderOptimizerPresent = false;
        bootOptimizerPresent = false;

        TreeSet<String> sortedIds = new TreeSet<>();
        if (installedModIdsAndNames != null) {
            for (Map.Entry<String, String> entry : installedModIdsAndNames.entrySet()) {
                if (entry.getKey() == null) continue;
                String id = entry.getKey().trim().toLowerCase(Locale.ROOT);
                if ("bstdlss".equals(id) || "minecraft".equals(id) || "forge".equals(id) || "neoforge".equals(id)) {
                    continue;
                }
                ConflictCategory cat = KNOWN_OPTIMIZATION_MODS.get(id);
                if (cat != null) {
                    String name = (entry.getValue() != null && !entry.getValue().trim().isEmpty())
                        ? entry.getValue().trim()
                        : id;
                    DETECTED_CONFLICTS.add(new DetectedConflict(id, name, cat));
                    sortedIds.add(id);

                    switch (cat) {
                        case VULKAN_BACKEND:
                            vulkanModPresent = true;
                            break;
                        case SHADER_MOD:
                            shaderModPresent = true;
                            break;
                        case CHUNK_RENDER_OPTIMIZER:
                            chunkRenderOptimizerPresent = true;
                            break;
                        case BOOT_AND_CPU_OPTIMIZER:
                            bootOptimizerPresent = true;
                            break;
                    }
                }
            }
        }
        conflictSignature = String.join("+", sortedIds);
    }

    private static Map<String, String> collectInstalledModMap() {
        Map<String, String> map = new HashMap<>();
        try {
            Class<?> modListClass = Class.forName("net.minecraftforge.fml.ModList");
            Method getMethod = modListClass.getMethod("get");
            Object modList = getMethod.invoke(null);
            if (modList != null) {
                Method getModsMethod = modListClass.getMethod("getMods");
                Object modsObj = getModsMethod.invoke(modList);
                if (modsObj instanceof Iterable) {
                    for (Object info : (Iterable<?>) modsObj) {
                        if (info == null) continue;
                        try {
                            Method getModId = info.getClass().getMethod("getModId");
                            Object idObj = getModId.invoke(info);
                            String id = idObj != null ? idObj.toString() : "";
                            String displayName = id;
                            try {
                                Method getDisplay = info.getClass().getMethod("getDisplayName");
                                Object dn = getDisplay.invoke(info);
                                if (dn != null) displayName = dn.toString();
                            } catch (Throwable ignored) {
                            }
                            if (!id.isEmpty()) {
                                map.put(id.toLowerCase(Locale.ROOT), displayName);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // OptiFine does not always register as a normal FML ModList entry when dropped as a coremod
        if (!map.containsKey("optifine")) {
            try {
                Class.forName("net.optifine.Config", false, ModCompatibilityManager.class.getClassLoader());
                map.put("optifine", "OptiFine");
            } catch (Throwable ignored) {
            }
        }
        return map;
    }

    private static void logStartupWarningBanner() {
        String names = getConflictDisplayNamesJoined();
        System.err.println("============================================================================");
        System.err.println("[BST DLSS] WARNING: OTHER OPTIMIZATION MODS DETECTED AT STARTUP!");
        System.err.println("[BST DLSS] Detected: " + names);
        System.err.println("[BST DLSS] Other optimization/render mods may conflict with BST DLSS.");
        System.err.println("[BST DLSS] Running them together is AT YOUR OWN RISK. BST DLSS will");
        System.err.println("[BST DLSS] still attempt safe adaptive optimization (non-optimization mods");
        System.err.println("[BST DLSS] remain 100% compatible).");
        System.err.println("============================================================================");
    }

    public static boolean hasConflicts() {
        return !DETECTED_CONFLICTS.isEmpty();
    }

    public static List<DetectedConflict> getDetectedConflicts() {
        return Collections.unmodifiableList(DETECTED_CONFLICTS);
    }

    public static String getConflictSignature() {
        return conflictSignature;
    }

    public static String getConflictDisplayNamesJoined() {
        if (DETECTED_CONFLICTS.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < DETECTED_CONFLICTS.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(DETECTED_CONFLICTS.get(i).getDisplayName());
        }
        return sb.toString();
    }

    public static boolean isVulkanModPresent() { return vulkanModPresent; }
    public static boolean isShaderModPresent() { return shaderModPresent; }
    public static boolean isChunkRenderOptimizerPresent() { return chunkRenderOptimizerPresent; }
    public static boolean isBootOptimizerPresent() { return bootOptimizerPresent; }

    /**
     * Should we display the startup modal warning on the Main Menu (TitleScreen)?
     */
    public static boolean shouldShowStartupConflictModal() {
        if (!hasConflicts() || modalAcknowledgedThisSession) {
            return false;
        }
        BstDlssConfig cfg = BstDlssConfig.get();
        if (!cfg.isShowConflictWarning()) {
            return false;
        }
        // Always warn again if the user added or changed the optimization mod list
        String acceptedSig = cfg.getAcceptedConflictSignature();
        return acceptedSig == null || !acceptedSig.equals(conflictSignature);
    }

    public static void acknowledgeForThisSession() {
        modalAcknowledgedThisSession = true;
    }

    public static void acceptOwnRiskPermanently() {
        modalAcknowledgedThisSession = true;
        BstDlssConfig cfg = BstDlssConfig.get();
        cfg.setAcceptedConflictSignature(conflictSignature);
    }

    public static String getLocalizedAdaptiveSummary() {
        if (!hasConflicts()) {
            return I18n.get("compat.status.clean");
        }
        if (vulkanModPresent) {
            return I18n.get("compat.status.vulkan_safe");
        }
        return I18n.format("compat.status.adaptive", DETECTED_CONFLICTS.size());
    }

    public static synchronized void resetForTesting() {
        scanned = false;
        DETECTED_CONFLICTS.clear();
        conflictSignature = "";
        vulkanModPresent = false;
        shaderModPresent = false;
        chunkRenderOptimizerPresent = false;
        bootOptimizerPresent = false;
        modalAcknowledgedThisSession = false;
    }
}

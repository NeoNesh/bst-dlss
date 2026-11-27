package dev.bstdlss;

import dev.bstdlss.bridge.McRuntimeBridge;
import dev.bstdlss.compat.ModCompatibilityManager;
import dev.bstdlss.config.BstDlssConfig;
import dev.bstdlss.render.BstDlssPipeline;
import dev.bstdlss.update.UpdateChecker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class CompatibilityAndUpdateTest {

    @BeforeEach
    public void reset() {
        ModCompatibilityManager.resetForTesting();
        UpdateChecker.resetForTesting();
    }

    @Test
    public void testContentModsAreFullCompatibilityWithZeroConflictWarnings(@TempDir Path tempDir) {
        BstDlssConfig.get().load(tempDir.toFile());

        Map<String, String> contentModsOnly = new HashMap<>();
        contentModsOnly.put("minecraft", "Minecraft");
        contentModsOnly.put("forge", "Forge");
        contentModsOnly.put("bstdlss", "BST DLSS");
        contentModsOnly.put("create", "Create");
        contentModsOnly.put("jei", "Just Enough Items");
        contentModsOnly.put("mekanism", "Mekanism");
        contentModsOnly.put("botania", "Botania");
        contentModsOnly.put("journeymap", "JourneyMap");
        contentModsOnly.put("xaerosminimap", "Xaero's Minimap");
        contentModsOnly.put("twilightforest", "Twilight Forest");

        ModCompatibilityManager.analyzeMods(contentModsOnly);

        assertFalse(ModCompatibilityManager.hasConflicts(), "Content/gameplay/UI mods must NOT trigger conflict warnings");
        assertFalse(ModCompatibilityManager.shouldShowStartupConflictModal());
        assertFalse(ModCompatibilityManager.isVulkanModPresent());
        assertFalse(ModCompatibilityManager.isShaderModPresent());
        assertFalse(ModCompatibilityManager.isChunkRenderOptimizerPresent());
        assertFalse(ModCompatibilityManager.isBootOptimizerPresent());
    }

    @Test
    public void testOptimizationModsDetectionAndOwnRiskPersistence(@TempDir Path tempDir) {
        BstDlssConfig.get().load(tempDir.toFile());

        Map<String, String> mods = new HashMap<>();
        mods.put("create", "Create");
        mods.put("embeddium", "Embeddium");
        mods.put("oculus", "Oculus");
        mods.put("modernfix", "ModernFix");

        ModCompatibilityManager.analyzeMods(mods);

        assertTrue(ModCompatibilityManager.hasConflicts());
        assertEquals(3, ModCompatibilityManager.getDetectedConflicts().size());
        assertTrue(ModCompatibilityManager.isChunkRenderOptimizerPresent());
        assertTrue(ModCompatibilityManager.isShaderModPresent());
        assertTrue(ModCompatibilityManager.isBootOptimizerPresent());
        assertFalse(ModCompatibilityManager.isVulkanModPresent());
        assertTrue(ModCompatibilityManager.shouldShowStartupConflictModal());

        // Accept permanently for current modpack
        ModCompatibilityManager.acceptOwnRiskPermanently();
        assertFalse(ModCompatibilityManager.shouldShowStartupConflictModal());

        // Adding another optimization mod changes signature and must warn the user again
        mods.put("optifine", "OptiFine");
        ModCompatibilityManager.resetForTesting();
        ModCompatibilityManager.analyzeMods(mods);
        assertTrue(ModCompatibilityManager.shouldShowStartupConflictModal(),
            "Modal must re-appear if the user adds a new optimization mod");
    }

    @Test
    public void testVulkanModSafeBypassFlag() {
        Map<String, String> mods = new HashMap<>();
        mods.put("vulkanmod", "VulkanMod");
        ModCompatibilityManager.analyzeMods(mods);

        assertTrue(ModCompatibilityManager.hasConflicts());
        assertTrue(ModCompatibilityManager.isVulkanModPresent());
    }

    @Test
    public void testSemverComparisonAndModrinthJsonUpdateDetection() {
        assertTrue(UpdateChecker.compareSemver("1.3.0", "1.2.0") > 0);
        assertTrue(UpdateChecker.compareSemver("1.10.0", "1.2.9") > 0);
        assertTrue(UpdateChecker.compareSemver("2.0.0-alpha", "1.9.9") > 0);
        assertEquals(0, UpdateChecker.compareSemver("1.2.0", "v1.2.0-mc1.20.1"));
        assertTrue(UpdateChecker.compareSemver("1.1.0", "1.2.0") < 0);

        String sampleApiResponse = "[" +
            "{\"game_versions\":[\"1.20.1\"],\"version_number\":\"1.3.0\",\"name\":\"BST DLSS 1.3.0 Super Update\",\"status\":\"listed\",\"dependencies\":[]}," +
            "{\"game_versions\":[\"1.20.1\"],\"version_number\":\"1.1.0\",\"name\":\"BST DLSS 1.1.0\",\"status\":\"listed\",\"dependencies\":[]}" +
            "]";

        boolean found = UpdateChecker.parseAndEvaluateResponse(sampleApiResponse, "1.2.0");
        assertTrue(found, "Should detect v1.3.0 as newer than v1.2.0");
        assertTrue(UpdateChecker.isUpdateAvailable());
        assertEquals("1.3.0", UpdateChecker.getLatestVersion());
        assertEquals("BST DLSS 1.3.0 Super Update", UpdateChecker.getLatestChangelogName());
    }

    @Test
    public void testNegativeMipmapLodBiasMath() {
        float offBias = BstDlssPipeline.computeRecommendedLodBias(1280, 1920, false);
        assertEquals(0.0f, offBias, 0.0001f);

        float qualityBias = BstDlssPipeline.computeRecommendedLodBias(1280, 1920, true);
        // log2(0.6667) - 0.45 ~= -1.035
        assertTrue(qualityBias <= -0.8f && qualityBias >= -1.75f,
            "Quality LOD bias must be strongly negative to prevent distant blur: " + qualityBias);

        float dlaaBias = BstDlssPipeline.computeRecommendedLodBias(1920, 1920, true);
        // 0 - 0.45 = -0.45
        assertEquals(-0.45f, dlaaBias, 0.01f);
    }

    @Test
    public void testRuntimeHelpersSafeWithoutOpenGlOrMinecraft() {
        assertDoesNotThrow(() -> {
            assertEquals(0, McRuntimeBridge.getLevelIdentityHash());
            assertEquals(12, McRuntimeBridge.getRenderDistanceChunks());
            assertFalse(McRuntimeBridge.isMainOrWorldFramebufferBound(null));
            assertFalse(McRuntimeBridge.sendLocalChatMessage("Test message", "https://modrinth.com/mod/bst-dlss"));
            McRuntimeBridge.applyTextureLodBias(-1.0f, 16.0f);
        });
    }
}

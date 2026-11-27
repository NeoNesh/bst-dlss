package dev.bstdlss;

import dev.bstdlss.boot.FastBootEngine;
import dev.bstdlss.bridge.McRuntimeBridge;
import dev.bstdlss.compat.ModCompatibilityManager;
import dev.bstdlss.config.BstDlssConfig;
import dev.bstdlss.render.BstDlssPipeline;
import dev.bstdlss.update.UpdateChecker;
import net.minecraftforge.fml.common.Mod;

import java.io.File;

/**
 * Main Forge Mod Entrypoint for BST DLSS (NVIDIA RTX 20xx - 50xx Hardware Upscaler).
 * Features Crystal Horizon distant sharpness, non-blocking update alerts, adaptive mod compatibility,
 * and Fast Boot Turbo Startup Engine across Minecraft Forge 1.18.2 through 26.3+.
 */
@Mod(BstDlssMod.MOD_ID)
public class BstDlssMod {
    public static final String MOD_ID = "bstdlss";
    public static final String MOD_NAME = "BST DLSS - RTX Hardware Upscaler";
    public static final String VERSION = "1.2.0";

    public BstDlssMod() {
        initializeMod();
    }

    private static synchronized void initializeMod() {
        try {
            // Safe Dedicated Server guard: BST DLSS is strictly client-side
            if (!McRuntimeBridge.isClientDistribution()) {
                return;
            }

            File gameDir = McRuntimeBridge.getGameDirectory();
            BstDlssConfig.get().load(gameDir);

            // Detect third-party optimization mods immediately at launch & warn clearly
            ModCompatibilityManager.scanAndWarnAtStartup();

            // Accelerate launch & pre-warm native D3D11/NGX in background
            FastBootEngine.start(gameDir);

            // Non-blocking Modrinth version update check
            UpdateChecker.startAsync();

            McRuntimeBridge.registerForgeEvents(
                BstDlssPipeline::onFrameStart,
                BstDlssPipeline::onWorldViewportLock,
                BstDlssPipeline::onWorldRenderComplete,
                BstDlssPipeline::onFrameEnd
            );
        } catch (Throwable ignored) {
        }
    }
}

package dev.bstdlss.config;

/**
 * NVIDIA DLSS Super Resolution Quality Modes supported on RTX 20xx, 30xx, 40xx, and 50xx GPUs.
 */
public enum DlssQualityMode {
    OFF(1.00f, -1),
    HYPER_PERFORMANCE(0.25f, 3),
    ULTRA_PERFORMANCE(0.3333333f, 3),
    PERFORMANCE(0.50f, 0),
    BALANCED(0.58f, 1),
    QUALITY(0.6666667f, 2),
    ULTRA_QUALITY(0.77f, 4),
    DLAA(1.00f, 5);

    private final float renderScale;
    private final int ngxPerfQualityValue;

    DlssQualityMode(float renderScale, int ngxPerfQualityValue) {
        this.renderScale = renderScale;
        this.ngxPerfQualityValue = ngxPerfQualityValue;
    }

    public String getDisplayName() {
        return dev.bstdlss.i18n.I18n.get("mode." + name().toLowerCase(java.util.Locale.ROOT));
    }

    public float getRenderScale() {
        return renderScale;
    }

    public int getNgxPerfQualityValue() {
        return ngxPerfQualityValue;
    }

    public boolean isEnabled() {
        return this != OFF;
    }

    public int computeRenderDimension(int outputDim) {
        if (this == OFF || this == DLAA) {
            return Math.max(64, outputDim & ~1);
        }
        int scaled = Math.round(outputDim * renderScale);
        scaled &= ~1; // Align to 2-pixel boundary for Tensor Core evaluation
        return Math.max(64, scaled);
    }

    public DlssQualityMode next() {
        DlssQualityMode[] values = values();
        return values[(this.ordinal() + 1) % values.length];
    }
}

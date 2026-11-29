package dev.bstdlss.config;

/**
 * NVIDIA NGX DLSS Neural Network Presets (CNN & DLSS 4 Transformer profiles).
 * Supported across RTX 20xx, 30xx, 40xx, and 50xx series.
 */
public enum DlssPreset {
    DEFAULT(0),
    PRESET_C(3),
    PRESET_D(4),
    PRESET_E(5),
    PRESET_J(10),
    PRESET_K(11);

    private final int ngxPresetValue;

    DlssPreset(int ngxPresetValue) {
        this.ngxPresetValue = ngxPresetValue;
    }

    public String getDisplayName() {
        return dev.bstdlss.i18n.I18n.get("preset." + name().toLowerCase(java.util.Locale.ROOT));
    }

    public int getNgxPresetValue() {
        return ngxPresetValue;
    }

    public DlssPreset next() {
        DlssPreset[] vals = values();
        return vals[(this.ordinal() + 1) % vals.length];
    }
}

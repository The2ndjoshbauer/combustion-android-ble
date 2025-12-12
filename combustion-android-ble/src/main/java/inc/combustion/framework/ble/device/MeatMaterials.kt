package inc.combustion.framework.ble.device

/**
 * Physical properties of different food types.
 *
 * @param displayName The UI-friendly name.
 * @param diffusivity (alpha) How fast heat spreads (m^2/s).
 * @param thermalConductivity (k) How well it conducts heat (W/mK).
 * @param waterContentPercent Used for calculating "The Stall" later (0.0 - 1.0).
 */
enum class MeatMaterials(
    val displayName: String,
    val diffusivity: Double,
    val thermalConductivity: Double,
    val waterContentPercent: Double
) {
    BEEF_STEAK("Beef Steak", 1.3e-7, 0.48, 0.65),
    BEEF_BRISKET("Beef Brisket", 1.2e-7, 0.45, 0.55), // High fat = slower diffusion
    PORK_SHOULDER("Pork Shoulder", 1.35e-7, 0.47, 0.60),
    POULTRY("Chicken/Turkey", 1.4e-7, 0.50, 0.74),
    FISH("Salmon/Cod", 1.5e-7, 0.55, 0.78), // High water = fast diffusion
    
    // Testing constant
    COPPER_BLOCK("Calibration Block", 1.1e-4, 400.0, 0.0);
}
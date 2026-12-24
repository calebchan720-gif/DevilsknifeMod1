package devilsknife;

import net.minecraft.util.Formatting;

enum Mode {
    HEART("Heart", "Heart Bombs", Formatting.RED),
    CLUB("Club", "Club Attack", Formatting.GREEN),
    SPADE("Spade", "5 Spade Attack", Formatting.BLUE),
    DIAMOND("Diamond", "Diamond Knives", Formatting.GOLD);

    final String label;
    final String ability;
    final Formatting color;

    Mode(String label, String ability, Formatting color) {
        this.label = label;
        this.ability = ability;
        this.color = color;
    }

    boolean usesFinalChaos() { return this == HEART || this == CLUB; }
    String chaosName() { return usesFinalChaos() ? "Final Chaos" : "Scythe Chaos"; }
    Mode next() { return values()[(ordinal() + 1) % values().length]; }
}

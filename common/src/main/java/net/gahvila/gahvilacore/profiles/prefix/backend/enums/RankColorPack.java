package net.gahvila.gahvilacore.profiles.prefix.backend.enums;

import net.gahvila.gahvilacore.profiles.prefix.backend.enums.prefixtype.Gradient;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.prefixtype.Single;
import net.gahvila.gahvilacore.i18n.Language;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Organizes all {@link Single} colors and {@link Gradient} styles into rank-tiered color packs.
 * Higher ranks automatically inherit all lower rank color packs.
 */
public enum RankColorPack {

    DEFAULT(
            "Oletus",
            "default",
            0,
            "Perusvärit kaikille pelaajille",
            List.of(
                    Single.VALKOINEN,
                    Single.HARMAA,
                    Single.TUMMANHARMAA,
                    Single.TURKOOSI,
                    Single.SININEN,
                    Single.VIHREA
            ),
            List.of()
    ),

    MOCHA(
            "Mocha",
            "mocha",
            1,
            "Klassiset värit, kahvisävyt ja luontoliukuvärit",
            List.of(
                    Single.MUSTA,
                    Single.TUMMANSININEN,
                    Single.TUMMANVIHREA,
                    Single.TUMMANTURKOOSI,
                    Single.TUMMANPUNAINEN,
                    Single.TUMMANVIOLETTI,
                    Single.PUNAINEN,
                    Single.KELTAINEN,
                    Single.PINKKI,
                    Single.KULTA,
                    Single.KAHVI,
                    Single.RUSKEA,
                    Single.TUMMANRUSKEA,
                    Single.GAHVILA
            ),
            List.of(
                    Gradient.KAHVI,
                    Gradient.KARAMELLI,
                    Gradient.METSANVIHREA,
                    Gradient.KIRKASTAIVAS,
                    Gradient.MERI,
                    Gradient.PEHMEAKELTAINEN,
                    Gradient.MUSTAVALKOINEN,
                    Gradient.MYRSKY,
                    Gradient.OMENA,
                    Gradient.KURPITSA
            )
    ),

    LATTE(
            "Latte",
            "latte",
            2,
            "Pastellit, pehmeät sävyt ja lippuliukuvärit",
            List.of(
                    Single.GAHVILA2,
                    Single.KERMA,
                    Single.LUU,
                    Single.BRONSSI,
                    Single.KUPARI,
                    Single.MERIPIHKA,
                    Single.PORKKANA,
                    Single.VAUVANSININEN,
                    Single.AERO,
                    Single.DENIM
            ),
            List.of(
                    Gradient.MAITOKAHVI,
                    Gradient.RUUSUKULTA,
                    Gradient.HATTARA,
                    Gradient.LAVENTELI,
                    Gradient.LIMONADI,
                    Gradient.MOJITO,
                    Gradient.MEHUKASORANSSI,
                    Gradient.ILTARUSKO,
                    Gradient.SUMUINENAURINGONLASKU,
                    Gradient.MYKISTETTYPUNAINEN,
                    Gradient.SUOMI1,
                    Gradient.SUOMI2,
                    Gradient.RANSKA,
                    Gradient.ECUADOR
            )
    ),

    CORTADO(
            "Cortado",
            "cortado",
            3,
            "Rohkeat erikoisvärit ja teemaliukuvärit",
            List.of(
                    Single.KIRKKAANPUNAINEN,
                    Single.VESIMELOONI,
                    Single.HALFLIFE,
                    Single.ANDROID,
                    Single.VANHAANDROID,
                    Single.BLURPLE,
                    Single.NEWBLURPLE,
                    Single.MUNAKOISO,
                    Single.LUUMU,
                    Single.TUMMAOLIIVI
            ),
            List.of(
                    Gradient.AURINGONNOUSU,
                    Gradient.LIEKKI,
                    Gradient.TULENPUNAINEN,
                    Gradient.VESIMELOONI,
                    Gradient.LIMETINVIHREA,
                    Gradient.MUNAKOISO,
                    Gradient.KESKIYONVIOLETTI,
                    Gradient.YOTAIVAS,
                    Gradient.NAAMIOINTI,
                    Gradient.PIKKUPANDA,
                    Gradient.ZOMBI,
                    Gradient.JOULU1,
                    Gradient.JOULU2,
                    Gradient.IKEA,
                    Gradient.AMERIKKA,
                    Gradient.HEHKUVAKULLANRUSKEA
            )
    ),

    ESPRESSO(
            "Espresso",
            "espresso",
            4,
            "Harvinaiset jalokivi-, revontuli- ja erikoisliukuvärit",
            List.of(),
            List.of(
                    Gradient.KULTA,
                    Gradient.SMARAGDI,
                    Gradient.RUBIINI,
                    Gradient.REVONTULI,
                    Gradient.TAHTIPOLY,
                    Gradient.SATEENKAARI,
                    Gradient.VAPORWAVE,
                    Gradient.TITANHOLO,
                    Gradient.DRAGONLORE,
                    Gradient.STEAMPUNK,
                    Gradient.DOOM,
                    Gradient.PELTIMIES,
                    Gradient.LEPAKKOMIES,
                    Gradient.PAHAPOSSU,
                    Gradient.PETERGRIFFIN,
                    Gradient.SIGNAALITON
            )
    );

    private static final Map<Single, RankColorPack> SINGLE_LOOKUP = new EnumMap<>(Single.class);
    private static final Map<Gradient, RankColorPack> GRADIENT_LOOKUP = new EnumMap<>(Gradient.class);

    static {
        for (RankColorPack pack : values()) {
            for (Single s : pack.singles) {
                SINGLE_LOOKUP.put(s, pack);
            }
            for (Gradient g : pack.gradients) {
                GRADIENT_LOOKUP.put(g, pack);
            }
        }
    }

    private final String displayName;
    private final String luckpermsGroup;
    private final int tierOrder;
    private final String description;
    private final List<Single> singles;
    private final List<Gradient> gradients;

    RankColorPack(
            String displayName,
            String luckpermsGroup,
            int tierOrder,
            String description,
            List<Single> singles,
            List<Gradient> gradients
    ) {
        this.displayName = displayName;
        this.luckpermsGroup = luckpermsGroup;
        this.tierOrder = tierOrder;
        this.description = description;
        this.singles = Collections.unmodifiableList(singles);
        this.gradients = Collections.unmodifiableList(gradients);
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDisplayName(Language language) {
        if (this == DEFAULT && language == Language.EN) {
            return "Default";
        }
        return displayName;
    }

    public String getLuckpermsGroup() {
        return luckpermsGroup;
    }

    public int getTierOrder() {
        return tierOrder;
    }

    public String getDescription() {
        return description;
    }

    public String getDescription(Language language) {
        if (language != Language.EN) {
            return description;
        }
        return switch (this) {
            case DEFAULT -> "Basic colors for all players";
            case MOCHA -> "Classic colors, coffee tones, and nature gradients";
            case LATTE -> "Pastels, soft tones, and flag gradients";
            case CORTADO -> "Bold specialty colors and themed gradients";
            case ESPRESSO -> "Rare gemstone, aurora, and special gradients";
        };
    }

    public List<Single> getSingles() {
        return singles;
    }

    public List<Gradient> getGradients() {
        return gradients;
    }

    public int getTotalColorCount() {
        return singles.size() + gradients.size();
    }

    public String getPermissionNode() {
        return "gahvilacore.colorpack." + name().toLowerCase(Locale.ROOT);
    }

    public static RankColorPack forSingle(Single single) {
        if (single == null) return DEFAULT;
        return SINGLE_LOOKUP.getOrDefault(single, ESPRESSO);
    }

    public static RankColorPack forGradient(Gradient gradient) {
        if (gradient == null) return ESPRESSO;
        return GRADIENT_LOOKUP.getOrDefault(gradient, ESPRESSO);
    }

    public static RankColorPack forGroupId(String id) {
        if (id == null || id.isBlank()) return null;
        String norm = id.trim().toLowerCase(Locale.ROOT);
        for (RankColorPack pack : values()) {
            if (pack.luckpermsGroup.equals(norm) || pack.name().equalsIgnoreCase(norm)) {
                return pack;
            }
        }
        return null;
    }

    /**
     * Builds a short Finnish summary of the colors unlocked by this pack (e.g. "+14 väriä, +10 liukuväriä").
     */
    public String formatUnlockSummary() {
        return formatUnlockSummary(Language.FI);
    }

    public String formatUnlockSummary(Language language) {
        boolean en = language == Language.EN;
        if (!singles.isEmpty() && !gradients.isEmpty()) {
            return en
                    ? "<yellow>+" + singles.size() + "</yellow> <white>colors & </white><yellow>+" + gradients.size() + "</yellow> <white>gradients</white>"
                    : "<yellow>+" + singles.size() + "</yellow> <white>väriä & </white><yellow>+" + gradients.size() + "</yellow> <white>liukuväriä</white>";
        } else if (!singles.isEmpty()) {
            return en
                    ? "<yellow>+" + singles.size() + "</yellow> <white>colors</white>"
                    : "<yellow>+" + singles.size() + "</yellow> <white>väriä</white>";
        } else if (!gradients.isEmpty()) {
            return en
                    ? "<yellow>+" + gradients.size() + "</yellow> <white>gradients</white>"
                    : "<yellow>+" + gradients.size() + "</yellow> <white>liukuväriä</white>";
        }
        return "";
    }
}

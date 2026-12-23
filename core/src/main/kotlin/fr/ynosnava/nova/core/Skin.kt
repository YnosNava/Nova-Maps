package fr.ynosnava.nova.core

/** Un thème de couleurs. Écrit par themes.py avec son jumeau du site, js/themes.js : les deux doivent rester égaux. */
enum class Look(val label: String) { NOVA("Nova"), FAIRPHONE("Fairphone"), PAPIER("Papier"), CUSTOM("Le vôtre") }

/**
 * Toutes les couleurs d'un écran, panneaux et carte. [signal] : textes et traits d'accent ; [fill] : boutons pleins ;
 * [light] : panneaux clairs. Nova garde ses panneaux sombres de jour comme de nuit : seule sa carte s'éclaircit.
 */
class Skin(
    val light: Boolean, val night: Boolean,
    val void: Int, val panel: Int, val raised: Int, val signal: Int, val fill: Int, val onFill: Int,
    val online: Int, val offline: Int, val warn: Int, val ink: Int, val muted: Int, val dim: Int,
    val motorway: Int, val road: Int, val route: Int, val routeCasing: Int, val alt: Int, val altCasing: Int,
    val lowBack: Int, val midBack: Int, val highBack: Int, val over: Int, val police: Int, val shieldA: Int,
    val shieldN: Int, val shieldD: Int, val lowInk: Int, val midInk: Int, val highInk: Int,
    val map: Map,
) {
    /** Les couleurs du fond de carte. */
    class Map(
        val land: String, val park: String, val built: String, val water: String, val building: String,
        val casing: String, val minor: String, val secondary: String, val primary: String, val motorwayRoad: String,
        val path: String, val rail: String, val text: String, val label: String, val halo: String,
        val waterText: String, val border: String,
    )

    companion object {
        fun of(look: Look, night: Boolean, custom: CustomColors = CustomColors()): Skin = when (look) {
            Look.NOVA -> if (night) novaNight else novaDay
            Look.FAIRPHONE -> if (night) fairphoneNight else fairphoneDay
            Look.PAPIER -> if (night) papierNight else papierDay
            Look.CUSTOM -> CustomSkin.of(custom, night)
        }

        private val novaNight = Skin(
            false, true,
            void = 0xFF090A10.toInt(), panel = 0xFF121420.toInt(), raised = 0xFF1A1D2C.toInt(), signal = 0xFF22D3EE.toInt(),
            fill = 0xFF22D3EE.toInt(), onFill = 0xFF04222A.toInt(), online = 0xFF4ADE80.toInt(), offline = 0xFFFB7185.toInt(),
            warn = 0xFFF5B544.toInt(), ink = 0xFFEEF0F6.toInt(), muted = 0xFF9A9EB5.toInt(), dim = 0xFF4B4F63.toInt(),
            motorway = 0xFF6EA8FF.toInt(), road = 0xFFF2CC5B.toInt(), route = 0xFF22D3EE.toInt(), routeCasing = 0xFF06404B.toInt(),
            alt = 0xFF2450D8.toInt(), altCasing = 0xFF9DB8FF.toInt(), lowBack = 0xFF10291C.toInt(), midBack = 0xFF2A2413.toInt(),
            highBack = 0xFF2F151D.toInt(), over = 0xFF3A1420.toInt(), police = 0xFF7DA2FF.toInt(), shieldA = 0xFF9CC3FF.toInt(),
            shieldN = 0xFFFF9DAB.toInt(), shieldD = 0xFFF2CC5B.toInt(), lowInk = 0xFF4ADE80.toInt(), midInk = 0xFFF2CC5B.toInt(),
            highInk = 0xFFFB7185.toInt(),
            map = Map(
                land = "#0d0f17", park = "#0f1b1a", built = "#10131d", water = "#0a2230", building = "#161a27",
                casing = "#07080d", minor = "#262b3c", secondary = "#343b52", primary = "#46506e", motorwayRoad = "#5f6d95",
                path = "#2f3a4a", rail = "#2a2f42", text = "#eef0f6", label = "#a3a8bf", halo = "#090a10",
                waterText = "#4f9fb8", border = "#454863",
            ),
        )
        private val novaDay = Skin(
            false, false,
            void = 0xFF090A10.toInt(), panel = 0xFF121420.toInt(), raised = 0xFF1A1D2C.toInt(), signal = 0xFF22D3EE.toInt(),
            fill = 0xFF22D3EE.toInt(), onFill = 0xFF04222A.toInt(), online = 0xFF4ADE80.toInt(), offline = 0xFFFB7185.toInt(),
            warn = 0xFFF5B544.toInt(), ink = 0xFFEEF0F6.toInt(), muted = 0xFF9A9EB5.toInt(), dim = 0xFF4B4F63.toInt(),
            motorway = 0xFF6EA8FF.toInt(), road = 0xFFF2CC5B.toInt(), route = 0xFF22D3EE.toInt(), routeCasing = 0xFF06404B.toInt(),
            alt = 0xFF2450D8.toInt(), altCasing = 0xFF14308A.toInt(), lowBack = 0xFF10291C.toInt(), midBack = 0xFF2A2413.toInt(),
            highBack = 0xFF2F151D.toInt(), over = 0xFF3A1420.toInt(), police = 0xFF7DA2FF.toInt(), shieldA = 0xFF9CC3FF.toInt(),
            shieldN = 0xFFFF9DAB.toInt(), shieldD = 0xFFF2CC5B.toInt(), lowInk = 0xFF4ADE80.toInt(), midInk = 0xFFF2CC5B.toInt(),
            highInk = 0xFFFB7185.toInt(),
            map = Map(
                land = "#f3f5f8", park = "#d9ecdc", built = "#eceff4", water = "#a9d8e8", building = "#e0e4ec",
                casing = "#c3c9d6", minor = "#ffffff", secondary = "#ffffff", primary = "#fdeeb8", motorwayRoad = "#f9c66b",
                path = "#c2cad6", rail = "#c8cdd8", text = "#12141f", label = "#4b5066", halo = "#ffffff",
                waterText = "#1f6f87", border = "#9aa0b5",
            ),
        )
        private val fairphoneNight = Skin(
            false, true,
            void = 0xFF1A1C1D.toInt(), panel = 0xFF232627.toInt(), raised = 0xFF303435.toInt(), signal = 0xFFCFF049.toInt(),
            fill = 0xFFCFF049.toInt(), onFill = 0xFF1C2020.toInt(), online = 0xFF7DDC8F.toInt(), offline = 0xFFFF8F86.toInt(),
            warn = 0xFFF3BD5B.toInt(), ink = 0xFFF3F5F1.toInt(), muted = 0xFFA8AFAC.toInt(), dim = 0xFF565D5B.toInt(),
            motorway = 0xFF8FB6F5.toInt(), road = 0xFFE8CF6A.toInt(), route = 0xFFCFF049.toInt(), routeCasing = 0xFF3A4712.toInt(),
            alt = 0xFF3F68D6.toInt(), altCasing = 0xFFB4C8FF.toInt(), lowBack = 0xFF1C3022.toInt(), midBack = 0xFF302B18.toInt(),
            highBack = 0xFF351F1D.toInt(), over = 0xFF3D1F1F.toInt(), police = 0xFF8FB0FF.toInt(), shieldA = 0xFFA9C6FA.toInt(),
            shieldN = 0xFFFFA9A2.toInt(), shieldD = 0xFFE8CF6A.toInt(), lowInk = 0xFF7DDC8F.toInt(), midInk = 0xFFE8CF6A.toInt(),
            highInk = 0xFFFF8F86.toInt(),
            map = Map(
                land = "#1f2122", park = "#25302a", built = "#222526", water = "#1d333c", building = "#292c2e",
                casing = "#141616", minor = "#34383a", secondary = "#444a4b", primary = "#5a6262", motorwayRoad = "#767f80",
                path = "#3d4443", rail = "#393e3f", text = "#f3f5f1", label = "#a8afac", halo = "#141616",
                waterText = "#7fb0c0", border = "#5c6464",
            ),
        )
        private val fairphoneDay = Skin(
            true, false,
            void = 0xFFFFFFFF.toInt(), panel = 0xFFFFFFFF.toInt(), raised = 0xFFEFF1EF.toInt(), signal = 0xFF1C2020.toInt(),
            fill = 0xFFCFF049.toInt(), onFill = 0xFF1C2020.toInt(), online = 0xFF1F7D3F.toInt(), offline = 0xFFC8323F.toInt(),
            warn = 0xFF935B00.toInt(), ink = 0xFF1C2020.toInt(), muted = 0xFF5B6360.toInt(), dim = 0xFFB9C0BD.toInt(),
            motorway = 0xFF2A62BD.toInt(), road = 0xFF806000.toInt(), route = 0xFFB7DC22.toInt(), routeCasing = 0xFF1C2020.toInt(),
            alt = 0xFF2450D8.toInt(), altCasing = 0xFF14308A.toInt(), lowBack = 0xFFE9F6EC.toInt(), midBack = 0xFFFBF5DC.toInt(),
            highBack = 0xFFFDEBEC.toInt(), over = 0xFFFDEBEC.toInt(), police = 0xFF1746C8.toInt(), shieldA = 0xFF2A62BD.toInt(),
            shieldN = 0xFFB52A3A.toInt(), shieldD = 0xFF7A5C00.toInt(), lowInk = 0xFF1F7D3F.toInt(), midInk = 0xFF806000.toInt(),
            highInk = 0xFFC8323F.toInt(),
            map = Map(
                land = "#fafbfa", park = "#e2f0d6", built = "#f3f5f3", water = "#bfe0ec", building = "#e6e9e7",
                casing = "#c9cfcc", minor = "#ffffff", secondary = "#ffffff", primary = "#eef0ee", motorwayRoad = "#dfe4e1",
                path = "#cdd3d0", rail = "#d2d7d4", text = "#1c2020", label = "#555d5a", halo = "#ffffff",
                waterText = "#2f7288", border = "#a3aba7",
            ),
        )
        private val papierNight = Skin(
            false, true,
            void = 0xFF26221C.toInt(), panel = 0xFF302B24.toInt(), raised = 0xFF3E372E.toInt(), signal = 0xFF7DDAC6.toInt(),
            fill = 0xFF7DDAC6.toInt(), onFill = 0xFF12332C.toInt(), online = 0xFFA9CF7F.toInt(), offline = 0xFFF0917A.toInt(),
            warn = 0xFFEDBD66.toInt(), ink = 0xFFF4EAD8.toInt(), muted = 0xFFBBAD98.toInt(), dim = 0xFF6A5F50.toInt(),
            motorway = 0xFF92B8E2.toInt(), road = 0xFFE9C46F.toInt(), route = 0xFF6FDCC4.toInt(), routeCasing = 0xFF1B4A40.toInt(),
            alt = 0xFF4A72C4.toInt(), altCasing = 0xFFC0D0F2.toInt(), lowBack = 0xFF2B3220.toInt(), midBack = 0xFF3A311C.toInt(),
            highBack = 0xFF40261F.toInt(), over = 0xFF4A2820.toInt(), police = 0xFF9DB8EE.toInt(), shieldA = 0xFFA9C8EA.toInt(),
            shieldN = 0xFFF5A895.toInt(), shieldD = 0xFFE9C46F.toInt(), lowInk = 0xFFA9CF7F.toInt(), midInk = 0xFFE9C46F.toInt(),
            highInk = 0xFFF0917A.toInt(),
            map = Map(
                land = "#2b2721", park = "#3a472a", built = "#312c25", water = "#27505f", building = "#40372b",
                casing = "#1e1a15", minor = "#4f4738", secondary = "#76653f", primary = "#ae8437", motorwayRoad = "#d4793f",
                path = "#57503f", rail = "#4d4539", text = "#f4ead8", label = "#c0b29c", halo = "#211d18",
                waterText = "#8cbccb", border = "#7a6c58",
            ),
        )
        private val papierDay = Skin(
            true, false,
            void = 0xFFF8F1E1.toInt(), panel = 0xFFFFFAF0.toInt(), raised = 0xFFEFE6D2.toInt(), signal = 0xFF17706F.toInt(),
            fill = 0xFF1F8280.toInt(), onFill = 0xFFFFFFFF.toInt(), online = 0xFF37722A.toInt(), offline = 0xFFB23827.toInt(),
            warn = 0xFF965300.toInt(), ink = 0xFF38302A.toInt(), muted = 0xFF6F6253.toInt(), dim = 0xFFC4B69E.toInt(),
            motorway = 0xFF3464A8.toInt(), road = 0xFF835F00.toInt(), route = 0xFF14918F.toInt(), routeCasing = 0xFF0B4A4A.toInt(),
            alt = 0xFF3B5FB4.toInt(), altCasing = 0xFF1F3A7A.toInt(), lowBack = 0xFFEEF3DC.toInt(), midBack = 0xFFFBF0CF.toInt(),
            highBack = 0xFFFBE6DD.toInt(), over = 0xFFFBE0D8.toInt(), police = 0xFF1746C8.toInt(), shieldA = 0xFF3464A8.toInt(),
            shieldN = 0xFFB53A2B.toInt(), shieldD = 0xFF7D5A00.toInt(), lowInk = 0xFF37722A.toInt(), midInk = 0xFF835F00.toInt(),
            highInk = 0xFFB23827.toInt(),
            map = Map(
                land = "#faf4e4", park = "#cfe3b0", built = "#f3e8d2", water = "#a9d4e6", building = "#e3cdb4",
                casing = "#bfa98a", minor = "#fffdf6", secondary = "#fbe08c", primary = "#f7b84e", motorwayRoad = "#ea8357",
                path = "#b69c78", rail = "#a8988a", text = "#38302a", label = "#6b5d4e", halo = "#fffaf0",
                waterText = "#2a6a88", border = "#a07f9c",
            ),
        )
    }
}

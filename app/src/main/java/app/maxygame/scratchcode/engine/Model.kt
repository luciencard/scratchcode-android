package app.maxygame.scratchcode.engine

/** Un costume : l'image (PNG, JPEG ou SVG) et son centre de rotation. */
class Costume(
    var name: String,
    val data: ByteArray,
    val format: String,
    var centerX: Double,
    var centerY: Double,
    val resolution: Int,
    val assetId: String,
)

/** Un son : le fichier (WAV ou MP3). */
class Sound(
    var name: String,
    val data: ByteArray,
    val format: String,
    val assetId: String,
) {
    var rate = 48000
    var sampleCount = 0
}

/** Un lutin ou la scène, tels qu'ils sont enregistrés dans le projet. */
class SpriteModel(
    var name: String,
    val isStage: Boolean,
    var code: String,
) {
    val costumes = ArrayList<Costume>()
    val sounds = ArrayList<Sound>()
    var x = 0.0
    var y = 0.0
    var direction = 90.0
    var size = 100.0
    var visible = true
    var costume = 0
    var rotationStyle = "all around"
    var layer = 0
    var draggable = false
    var volume = 100.0
    /** Variables et listes « pour ce lutin seulement » (pour la scène : « pour tous les lutins »). */
    val variables = LinkedHashMap<String, Any>()
    val lists = LinkedHashMap<String, MutableList<Any>>()
    /** Blocs d'origine du .sb3, gardés tels quels tant que le code n'a pas été modifié. */
    var originalBlocks: String? = null
    var originalComments: String? = null
    var codeEdited = false
    /** Identifiants Scratch des variables et listes (nom → id), gardés pour réenregistrer le même projet. */
    val varIds = HashMap<String, String>()
    val listIds = HashMap<String, String>()
    /** Le code contient des blocs que l'app ne sait pas écrire en texte (extensions…). */
    var unsupported = false
}

class ProjectModel(var name: String, val stage: SpriteModel) {
    val sprites = ArrayList<SpriteModel>()
    val all: List<SpriteModel> get() = listOf(stage) + sprites
    val broadcastIds = HashMap<String, String>()
    val extensions = LinkedHashSet<String>()
    var monitorsJson = "[]"
}

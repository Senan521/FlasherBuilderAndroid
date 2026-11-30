package app.flasherbuilder.data

enum class Phase { Idle, Running, Done, Failed }

data class Ui(
    val phase: Phase = Phase.Idle,
    val message: String = "",
    val progress: Float? = null,
    val resultPath: String? = null,
    /** Build sayfasındaki 5 satırdan şu an çalışan (0..4). 5: hepsi bitti. */
    val step: Int = 0,
    /** OTA cihazdan seçildiyse true (ilk adım "indiriliyor" değil "hazırlanıyor" gösterilir). */
    val fromFile: Boolean = false,
    /** true: gerçek bir build (ilerleme sayfası açılır). false: tarama/çıkarma gibi yan işlemler (küçük şerit). */
    val isBuild: Boolean = false,
) {
    val busy get() = phase == Phase.Running
}

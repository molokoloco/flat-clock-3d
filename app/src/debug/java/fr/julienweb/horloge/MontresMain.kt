package fr.julienweb.horloge

import fr.julienweb.horloge.settings.MyWatches
import fr.julienweb.horloge.settings.SavedWatch

/**
 * Contrôles de la lecture du JSON de « Mes montres », sur le téléphone (vrai org.json) et sans installer l'APK :
 *
 *     adb shell CLASSPATH=/data/local/tmp/flatclock.apk app_process / fr.julienweb.horloge.MontresMain
 */
object MontresMain {
    private var failed = 0

    private fun check(what: String, ok: Boolean) {
        println((if (ok) "ok   " else "ÉCHEC ") + what)
        if (!ok) failed++
    }

    private fun refused(what: String, text: String) = check("refusé : $what", runCatching { MyWatches.decode(text) }.isFailure)

    private fun one(fields: String) =
        MyWatches.decode("""{"appli":"Flat Clock 3D","format":1,"montres":[{$fields}]}""").single()

    @JvmStatic
    fun main(args: Array<String>) {
        val six = Preset.entries.map { SavedWatch("Ma « ${it.id} » é\"\\", it.style, it.motion) }
        check("aller-retour des six modèles", MyWatches.decode(MyWatches.encode(six)) == six)
        check("liste vide", MyWatches.decode(MyWatches.encode(emptyList())).isEmpty())
        check("marque d'ordre des octets", MyWatches.decode("\uFEFF" + MyWatches.encode(six)) == six)

        refused("vide", "")
        refused("pas du JSON", "bonjour")
        refused("tableau", "[]")
        refused("autre JSON", """{"format":1,"montres":[]}""")
        refused("sans montres", """{"appli":"Flat Clock 3D","format":1}""")
        check("version suivante reconnue", runCatching {
            MyWatches.decode("""{"appli":"Flat Clock 3D","format":2,"montres":[]}""")
        }.exceptionOrNull() is MyWatches.NewerFormat)

        val bare = one("")
        check("champs absents : montre de 2013", bare.style == ClockStyle.ORIGINAL_2013 && bare.motion == 100 && bare.name == "Montre 1")
        val wild = one(""""nom":"  a\n\tb  ","cadran":"rouge","aiguilles":"vert","police":3,"date":"peut-être","reflet":9999,"brillance":-5,"taille_brillance":1,"trait":1e9,"mouvement":-1""")
        check("valeurs folles bornées", wild.name == "a b" && wild.style == ClockStyle.ORIGINAL_2013.copy(
            glass = 200, shine = 0, shineSize = 50, streak = 100) && wild.motion == 0)
        val white = one(""""cadran":"#FFFFFF","aiguilles":"blanc"""")
        check("blanc sur blanc passé au noir", white.style.ink == Ink.BLACK)
        check("montre exportée avant la 3.7 : 12 heures", !one(""""cadran":"#F5FF00"""").style.h24)
        check("cadran sur 24 heures relu", one(""""24h":true""").style == ClockStyle.ORIGINAL_2013.copy(h24 = true))
        check("nom long coupé", one(""""nom":"${"x".repeat(300)}"""").name.length == MyWatches.NAME_MAX)
        check("montre qui n'est pas un objet sautée",
            MyWatches.decode("""{"appli":"Flat Clock 3D","format":1,"montres":[1,null,{"nom":"a"}]}""").size == 1)

        check("fichier trop gros refusé", runCatching { MyWatches.readCapped(ByteArray(300_000).inputStream()) }.isFailure)
        check("fichier lu en entier", String(MyWatches.readCapped(MyWatches.encode(six).byteInputStream())) == MyWatches.encode(six))

        check("réimport sans doublon", MyWatches.merge(six, six) == six)
        val a = SavedWatch("Soir", Preset.MONO.style, 80)
        val b = SavedWatch("soir", Preset.STATION.style, 30)
        check("nom pris : numéroté", MyWatches.merge(listOf(a), listOf(b)).map { it.name } == listOf("Soir", "soir 2"))
        val many = (0..80).map { SavedWatch("n", Preset.MONO.style, it) }
        val merged = MyWatches.merge(emptyList(), many)
        check("plafond et noms uniques", merged.size == MyWatches.MAX && merged.map { it.name.lowercase() }.toSet().size == MyWatches.MAX)
        val long = SavedWatch("y".repeat(24), Preset.MONO.style, 1)
        check("nom long numéroté sans dépasser", MyWatches.freeName(long.name, listOf(long)).length == 24)
        println(if (failed == 0) "TOUT EST BON" else "$failed ÉCHEC(S)")
        kotlin.system.exitProcess(if (failed == 0) 0 else 1)
    }
}

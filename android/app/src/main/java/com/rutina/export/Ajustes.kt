package com.rutina.export

import android.content.Context

/**
 * Lo poco que hay que recordar entre ejecuciones.
 *
 * En SharedPreferences privadas: en un movil sin root ninguna otra app puede
 * leerlas. No se usa EncryptedSharedPreferences porque Google la dejo obsoleta
 * en 2024 y el almacenamiento privado ya cubre el caso.
 *
 * El token debe ser fine-grained, limitado a ESTE repositorio y con permiso
 * de Contents (lectura y escritura) y nada mas. Si se filtra, lo peor que
 * puede hacer quien lo tenga es escribir en el repo de tu rutina.
 */
object Ajustes {
    private const val FICHERO = "rutina"
    private const val TOKEN = "github_token"
    private const val REPO = "github_repo"
    private const val ULTIMA = "ultima_subida"
    private const val DIAS = "dias"
    private const val PENDIENTE = "fitdays_pendiente"
    private const val SUBIR_FITDAYS = "subir_fitdays"
    private const val PERFIL = "fitdays_perfil"
    private const val SOLO_LOCAL = "fitdays_solo_local"
    private const val RUTA = "ruta"
    private const val MEDIDAS = "medidas"
    private const val HORA = "hora_min"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FICHERO, Context.MODE_PRIVATE)

    var Context.token: String
        get() = prefs(this).getString(TOKEN, "").orEmpty()
        set(v) { prefs(this).edit().putString(TOKEN, v.trim()).apply() }

    /** "usuario/repositorio" de GitHub. Sin valor por defecto: es de cada uno. */
    var Context.repo: String
        get() = prefs(this).getString(REPO, "").orEmpty()
        set(v) { prefs(this).edit().putString(REPO, v.trim()).apply() }

    /** Donde se deja el JSON dentro del repositorio. */
    var Context.ruta: String
        get() = prefs(this).getString(RUTA, "data/inbox/health.json").orEmpty()
        set(v) { prefs(this).edit().putString(RUTA, v.trim().ifEmpty { "data/inbox/health.json" }).apply() }

    var Context.ultimaSubida: String
        get() = prefs(this).getString(ULTIMA, "nunca").orEmpty()
        set(v) { prefs(this).edit().putString(ULTIMA, v).apply() }

    var Context.dias: Int
        get() = prefs(this).getInt(DIAS, 7)
        set(v) { prefs(this).edit().putInt(DIAS, v).apply() }

    /**
     * A que hora se ejecuta sola, en minutos desde medianoche.
     *
     * Se guarda en vez de estar fija en el codigo por una razon practica: la
     * unica forma de comprobar que la ejecucion automatica SALTA de verdad es
     * ponerla dentro de un rato y esperar. Con la hora fija eso obligaba a
     * recompilar e instalar dos veces, y cada instalacion apaga el servicio de
     * accesibilidad.
     */
    var Context.horaMin: Int
        get() = prefs(this).getInt(HORA, 20 * 60 + 45)
        set(v) { prefs(this).edit().putInt(HORA, v.coerceIn(0, 24 * 60 - 1)).apply() }

    /**
     * Si FitDays entra o no en la subida.
     *
     * Marcado por defecto: lo normal es subirlo todo. Se desmarca los dias en
     * que solo interesa lo que ya esta en el movil sin tocar nada (reloj y
     * Hevy) y no apetece que la app abra FitDays y pase medio minuto pulsando
     * botones por su cuenta.
     *
     * Se guarda, asi que tambien se salta la ejecucion automatica mientras
     * este desmarcado. Es a proposito: una casilla que se vuelve a marcar
     * sola esconderia que el movil sigue abriendo FitDays cada noche.
     */
    var Context.subirFitdays: Boolean
        get() = prefs(this).getBoolean(SUBIR_FITDAYS, true)
        set(v) { prefs(this).edit().putBoolean(SUBIR_FITDAYS, v).apply() }

    /** Dia (ISO) para el que queda pendiente exportar FitDays, o "" si no. */
    var Context.fitdaysPendiente: String
        get() = prefs(this).getString(PENDIENTE, "").orEmpty()
        set(v) { prefs(this).edit().putString(PENDIENTE, v).apply() }

    /** De que perfil de FitDays son los pesajes. Lo fija el primer export. */
    var Context.perfilFitdays: String
        get() = prefs(this).getString(PERFIL, "").orEmpty()
        set(v) { prefs(this).edit().putString(PERFIL, v).apply() }

    /**
     * Hasta cuando (epoch en ms) el export de FitDays se queda en el movil.
     *
     * Lo pone el PC antes de pedir un export: el fichero lo recoge el, y si
     * ademas lo subiera el movil habria dos push del mismo dato. Caduca solo,
     * para que un PC que se corta a medias no deje el movil sin subir.
     */
    var Context.soloLocalHasta: Long
        get() = prefs(this).getLong(SOLO_LOCAL, 0)
        set(v) { prefs(this).edit().putLong(SOLO_LOCAL, v).apply() }

    /**
     * Las tandas de cinta metrica, en JSON.
     *
     * Se guardan TODAS y se suben TODAS cada vez, no solo la ultima. Son
     * cuatro numeros por semana, no pesa nada, y asi da igual que el workflow
     * no haya llegado a importar la anterior: el importador se queda con la
     * ultima tanda de cada dia y repetirlas no rompe nada.
     */
    var Context.medidas: String
        get() = prefs(this).getString(MEDIDAS, "[]").orEmpty()
        set(v) { prefs(this).edit().putString(MEDIDAS, v).apply() }

    fun configurado(ctx: Context): Boolean = with(Ajustes) { ctx.token.isNotEmpty() }
}

package com.rutina.export

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import com.rutina.export.Ajustes.fitdaysPendiente
import com.rutina.export.Ajustes.perfilFitdays
import com.rutina.export.Ajustes.repo
import com.rutina.export.Ajustes.ruta
import com.rutina.export.Ajustes.soloLocalHasta
import com.rutina.export.Ajustes.subirFitdays
import com.rutina.export.Ajustes.token
import kotlinx.coroutines.CompletableDeferred
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Decide CUANDO se exporta FitDays y que se hace con el fichero. Los botones
 * los pulsa [FitdaysServicio]; el Excel entra por [RecibirActivity].
 *
 * Hay un limite que no se puede saltar: manejar la interfaz de otra app exige
 * la pantalla desbloqueada, porque Android no pinta una actividad ajena sobre
 * el bloqueo. Ni con accesibilidad ni con ADB. Asi que no se puede garantizar
 * una hora fija.
 *
 * No importa tanto como parece: el export de FitDays trae SIEMPRE el historico
 * completo, asi que saltarse dias no pierde nada, solo retrasa. Se marca el
 * dia como pendiente y se aprovecha el primer desbloqueo que haya.
 */
object Fitdays {

    const val PAQUETE = "cn.fitdays.fitdays"
    private const val TAG = "rutina"

    /**
     * Copia local, en la carpeta del pipeline. Nombre fijo a proposito: cada
     * export trae el historico entero, asi que el nuevo sustituye al anterior.
     * Con la fecha en el nombre se iban acumulando cuando algo fallaba.
     */
    const val FICHERO = "FitdaysData_ultimo.xlsx"
    private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    /** "Fitdays-ana-17-12-2026 12:32.xlsx" -> "ana" */
    private val NOMBRE = Regex("""^Fitdays-(.+)-\d{1,2}-\d{1,2}-\d{4}\D.*$""",
                               RegexOption.IGNORE_CASE)

    /** Lo que espera el servicio mientras [RecibirActivity] guarda y sube. */
    @Volatile private var recepcion: CompletableDeferred<String>? = null

    fun esperarFichero(): CompletableDeferred<String> =
        CompletableDeferred<String>().also { recepcion = it }

    fun avisar(resultado: Result<String>) {
        val espera = recepcion ?: return
        recepcion = null
        resultado.fold({ espera.complete(it) }, { espera.completeExceptionally(it) })
    }

    /**
     * Guarda el export y lo sube. Devuelve la frase que se ensena al usuario.
     *
     * El orden importa: primero la copia local y al final, solo si la subida
     * ha ido bien, se borra. Si falla la red, el fichero sigue en el movil.
     */
    fun recibir(ctx: Context, uri: Uri): String {
        val nombre = nombreDe(ctx, uri)
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("no puedo leer $nombre")
        // la app es un destino publico: cualquiera puede compartirle cualquier cosa
        require(nombre.startsWith("Fitdays", true) && esExcel(bytes)) {
            "«$nombre» no es un export de FitDays"
        }
        comprobarPerfil(ctx, nombre)

        Salud.escribir(ctx, FICHERO, bytes, XLSX)
        Log.i(TAG, "FitDays: guardado $FICHERO (${bytes.size / 1024} KB)")

        if (System.currentTimeMillis() < ctx.soloLocalHasta) {
            ctx.soloLocalHasta = 0
            return "Pesajes guardados para el PC"
        }
        if (ctx.token.isEmpty() || ctx.repo.isEmpty()) {
            Log.w(TAG, "FitDays exportado pero sin token o repositorio: no subo")
            return "Pesajes guardados en el móvil. Falta configurar GitHub para subirlos."
        }

        // Al lado del JSON de salud. Se sigue llamando .csv, como en la 1.x,
        // porque es el nombre que espera el workflow; el importador mira el
        // contenido y no la extension.
        val destino = ctx.ruta.substringBeforeLast('/', "data/inbox") + "/fitdays.csv"
        GitHub(ctx.token, ctx.repo).subir(
            destino, bytes,
            "movil: fitdays al ${LocalDateTime.now().withNano(0).toString().replace('T', ' ')}")
        Salud.borrar(ctx, FICHERO)
        return "Pesajes de FitDays subidos a GitHub"
    }

    /**
     * Que el export sea de la persona de siempre.
     *
     * Una cuenta de FitDays tiene varios perfiles, y exporta el que este
     * elegido en ese momento. Si alguien de casa se ha pesado y lo dejo en el
     * suyo, sus pesajes entrarian en el historico de otro, y ahi ya no hay
     * forma de distinguirlos. El primer export fija el perfil.
     */
    private fun comprobarPerfil(ctx: Context, nombre: String) {
        val perfil = NOMBRE.find(nombre)?.groupValues?.get(1) ?: return
        val mio = ctx.perfilFitdays
        if (mio.isEmpty()) ctx.perfilFitdays = perfil
        else check(mio == perfil) {
            "FitDays está en el perfil «$perfil» y el tuyo es «$mio». No lo subo."
        }
    }

    private fun nombreDe(ctx: Context, uri: Uri): String =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment.orEmpty()

    /** xlsx (un zip) o el xls antiguo (OLE2). */
    private fun esExcel(b: ByteArray): Boolean =
        b.size > 4 && ((b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()) ||
                       (b[0] == 0xD0.toByte() && b[1] == 0xCF.toByte()))

    /** Exporta ya si se puede; si no, lo deja apuntado para el proximo desbloqueo. */
    fun intentarOEsperar(ctx: Context) {
        // La casilla de la pantalla. Se comprueba aqui y no en cada sitio que
        // llama, que son dos (el boton de subir y el trabajo diario) y es facil
        // que manana sean tres.
        if (!ctx.subirFitdays) {
            Log.i(TAG, "FitDays: desmarcado en la pantalla, no lo toco")
            // que un pendiente de antes de desmarcarlo no salte al desbloquear
            ctx.fitdaysPendiente = ""
            return
        }
        if (!servicioActivo(ctx)) {
            Log.i(TAG, "FitDays: el servicio de accesibilidad esta apagado, no lo intento")
            return
        }
        val hoy = LocalDate.now().toString()
        if (TrabajoDiario.desbloqueado(ctx)) {
            Log.i(TAG, "FitDays: movil desbloqueado, exporto ahora")
            ctx.fitdaysPendiente = hoy
            FitdaysServicio.pedirExport()
        } else {
            Log.i(TAG, "FitDays: movil bloqueado, queda pendiente para el proximo desbloqueo")
            ctx.fitdaysPendiente = hoy
        }
    }

    fun hayPendiente(ctx: Context): Boolean =
        ctx.subirFitdays && ctx.fitdaysPendiente == LocalDate.now().toString()

    fun marcarHecho(ctx: Context) {
        ctx.fitdaysPendiente = ""
    }

    /** Si el usuario ha activado el servicio en Ajustes > Accesibilidad. */
    fun servicioActivo(ctx: Context): Boolean {
        val activos = Settings.Secure.getString(
            ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return activos.contains("${ctx.packageName}/${FitdaysServicio::class.java.name}")
    }
}

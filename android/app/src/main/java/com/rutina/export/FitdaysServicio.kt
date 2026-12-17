package com.rutina.export

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Hace el recorrido de FitDays desde dentro del movil, sin PC ni ADB.
 *
 * Los botones se buscan POR SU TEXTO, no por coordenadas. Dar toques en
 * posiciones fijas se rompe con cualquier cambio de diseno o de resolucion.
 *
 * La diferencia con hacerlo por ADB es que aqui se pulsa el NODO
 * (`performAction(ACTION_CLICK)`), no un punto de la pantalla: funciona aunque
 * el boton se mueva y no depende de la densidad.
 *
 * El recorrido en FitDays 2.0, que es una app nueva hecha en Flutter:
 *
 *     Hogar → Peso → Registros históricos → Ver todos los registros
 *           → ··· → Exportar datos → Seleccionar todo → Exportar
 *           → menú de compartir → Rutina Export
 *
 * Los textos se comparan ENTEROS, no "que contenga". No es manía: en el menú
 * ··· "Eliminar datos" está pegado a "Exportar datos", y en el de compartir
 * salen contactos de WhatsApp. Si algo no aparece tal cual, se para.
 */
class FitdaysServicio : AccessibilityService() {

    private val alcance = CoroutineScope(Dispatchers.Default)
    private var trabajando = false
    private var fallos = 0

    /** Cuando el usuario desbloquea, es el momento de aprovechar. */
    private val alDesbloquear = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (Fitdays.hayPendiente(applicationContext)) {
                Log.i(TAG, "Desbloqueo detectado y FitDays pendiente: lo hago ahora")
                exportar()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instancia = this
        registerReceiver(alDesbloquear, IntentFilter(Intent.ACTION_USER_PRESENT),
                         Context.RECEIVER_NOT_EXPORTED)
        Log.i(TAG, "Servicio de accesibilidad conectado")
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(alDesbloquear) }
        instancia = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    // --------------------------------------------------------------- recorrido

    fun exportar() {
        if (trabajando) return
        trabajando = true
        alcance.launch {
            try {
                recorrido()
                fallos = 0
                Fitdays.marcarHecho(applicationContext)
            } catch (e: Exception) {
                Log.e(TAG, "FitDays FALLO: ${e.message}")
                // Con el dia pendiente se reintenta en cada desbloqueo. Si
                // falla siempre (otro rediseno, otro perfil), FitDays se
                // abriria sola todo el dia: a la tercera se deja para manana.
                if (++fallos >= MAX_FALLOS) {
                    fallos = 0
                    Fitdays.marcarHecho(applicationContext)
                }
            } finally {
                // Pase lo que pase, no dejar encima ni FitDays ni un menu de
                // compartir a medias.
                performGlobalAction(GLOBAL_ACTION_HOME)
                trabajando = false
            }
        }
    }

    private suspend fun recorrido() {
        Log.i(TAG, "FitDays: abriendo la app")
        val lanzar = packageManager.getLaunchIntentForPackage(Fitdays.PAQUETE)
            ?: throw IllegalStateException("FitDays no esta instalada")
        // Sin CLEAR_TASK: con la tarea de FitDays ya abierta hacia que la app se
        // cerrara nada mas abrirse. Si se queda en una pantalla interna, de
        // volver al principio se encarga irAlInicio.
        lanzar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(lanzar)

        // Esperar a que FitDays sea de verdad la ventana activa. Un retardo
        // fijo no vale: la primera vez tarda mas y el recorrido empezaba a
        // buscar botones en una pantalla que todavia era la nuestra.
        esperarApp(Fitdays.PAQUETE)
        irAlInicio()

        pulsar("Hogar")
        pulsar("Peso")
        pulsar("Registros históricos")
        pulsar(VER_TODOS)
        // el calendario tambien tiene un ··· arriba: hay que haber salido de el
        esperarQueSeVaya(VER_TODOS)
        pulsarMenu()
        pulsar("Exportar datos")
        pulsar("Seleccionar todo")

        // se empieza a esperar ANTES de pulsar, para no perderse la llegada
        val fichero = Fitdays.esperarFichero()
        pulsar("Exportar")
        elegirseEnCompartir()
        Log.i(TAG, "FitDays: " + withTimeout(120_000) { fichero.await() })
    }

    // ------------------------------------------------------------------ toques

    /**
     * Deja FitDays en su pantalla principal, venga de donde venga.
     *
     * Si se quedo abierta en una pantalla interna hay que salir de ella: la
     * barra con "Hogar" solo esta en la principal. Se retrocede como lo haria
     * una persona, comprobando despues de cada paso.
     */
    private suspend fun irAlInicio(pasos: Int = 6) {
        repeat(pasos) {
            if (buscar { etiqueta(it) == "Hogar" } != null) return
            Log.i(TAG, "  no estoy en el inicio de FitDays, retrocedo")
            performGlobalAction(GLOBAL_ACTION_BACK)
            delay(1500)
            // si el retroceso nos saco de FitDays, volver a entrar
            if (rootInActiveWindow?.packageName != Fitdays.PAQUETE) {
                packageManager.getLaunchIntentForPackage(Fitdays.PAQUETE)?.let { i ->
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(i)
                }
                esperarApp(Fitdays.PAQUETE)
            }
        }
    }

    /** Bloquea hasta que la ventana activa pertenezca a [paquete]. */
    private suspend fun esperarApp(paquete: String, segundos: Int = 25) {
        var visto: CharSequence? = null
        repeat(segundos * 2) {
            val actual = rootInActiveWindow?.packageName
            if (actual == paquete) {
                Log.i(TAG, "  $paquete ya esta en pantalla")
                delay(1500)          // que termine de pintar
                return
            }
            if (actual != visto) {
                visto = actual
                Log.i(TAG, "  esperando a $paquete, ahora veo: ${actual ?: "nada"}")
            }
            delay(500)
        }
        throw IllegalStateException(
            "$paquete no llego a abrirse en ${segundos}s (lo ultimo que vi: ${visto ?: "nada"})")
    }

    /**
     * El texto de un nodo: su primera linea.
     *
     * Flutter junta en una sola descripcion todo lo que hay dentro de una
     * tarjeta, asi que la del peso es "Peso\n102.3\nkg\nAyer 10:33". La
     * primera linea es el titulo; el resto cambia cada dia.
     */
    private fun etiqueta(n: AccessibilityNodeInfo): String =
        (n.text?.takeIf { it.isNotBlank() } ?: n.contentDescription ?: "")
            .toString().trim().substringBefore('\n').trim()

    private suspend fun pulsar(texto: String, intentos: Int = 10) {
        repeat(intentos) {
            // primero los pulsables: el titulo de la pantalla puede llamarse
            // igual que el boton ("Peso", "Registros históricos")
            (buscar { it.isClickable && etiqueta(it) == texto }
                ?: buscar { etiqueta(it) == texto })?.let {
                Log.i(TAG, "  pulso '$texto'")
                clic(it)
                delay(1500)
                return
            }
            delay(1000)
        }
        throw IllegalStateException("No encuentro '$texto' en pantalla")
    }

    private suspend fun esperarQueSeVaya(texto: String) {
        repeat(10) {
            if (buscar { etiqueta(it) == texto } == null) return
            delay(500)
        }
        throw IllegalStateException("Sigo viendo '$texto' despues de pulsarlo")
    }

    /**
     * El boton ··· de arriba a la derecha, que FitDays dejo sin nombre.
     *
     * Es el unico pulsable sin texto pegado al borde derecho de la cabecera.
     * Equivocarse aqui no hace dano: lo siguiente es buscar "Exportar datos",
     * y si no esta se para.
     */
    private suspend fun pulsarMenu() {
        repeat(8) {
            val p = pantalla()
            buscar { n ->
                val r = Rect().also { n.getBoundsInScreen(it) }
                n.isClickable && etiqueta(n).isEmpty() && r.right >= p.width() * 0.95 &&
                    r.left > p.width() * 0.7 && r.bottom < p.height() * 0.15
            }?.let {
                Log.i(TAG, "  pulso el menu ···")
                clic(it)
                delay(1500)
                return
            }
            delay(1000)
        }
        throw IllegalStateException("No encuentro el menu ··· del historico")
    }

    /**
     * En el menu de compartir, elegir ESTA app y ninguna otra cosa.
     *
     * Ahi salen tambien los contactos de WhatsApp y Telegram, y lo que se
     * comparte son datos de salud. Por eso solo se pulsa un elemento cuyo
     * texto sea exactamente el nombre de la app, solo con ACTION_CLICK sobre
     * su propio contenedor y nunca con un gesto en un punto: el menu se
     * recoloca mientras carga los contactos, y el dedo caeria en otro sitio.
     */
    private suspend fun elegirseEnCompartir() {
        val yo = getString(R.string.app_name)
        var desplegado = false
        repeat(20) {
            val menu = windows.mapNotNull { it.root }
                .firstOrNull { it.packageName?.toString() in MENUS }
            if (menu != null) {
                contenedor(menu) { it.text?.toString() == yo }?.let {
                    Log.i(TAG, "  elijo '$yo' en el menu de compartir")
                    it.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return
                }
                // Samsung ensena las apps mas usadas y guarda el resto detras
                // de "More". Al final de esa fila esta; si no, se avanza.
                val mas = if (desplegado) null
                          else contenedor(menu) { it.text?.toString() in MAS }
                if (mas != null) {
                    desplegado = mas.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    buscar(menu) {
                        val id = it.viewIdResourceName.orEmpty()
                        it.isScrollable && "direct_share" !in id &&
                            (desplegado || "contentPanel" !in id)
                    }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                }
            }
            delay(1000)
        }
        throw IllegalStateException("No encuentro '$yo' en el menu de compartir")
    }

    /**
     * Pulsa el nodo, o el primer padre que si sea pulsable.
     *
     * El texto puede estar en un nodo dentro de un contenedor clicable:
     * pulsar el texto no hace nada, hay que subir.
     */
    private fun clic(nodo: AccessibilityNodeInfo) {
        var n: AccessibilityNodeInfo? = nodo
        repeat(5) {
            if (n == null) return@repeat
            if (n.isClickable) {
                n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
            n = n.parent
        }
        // ningun padre es pulsable: se toca en su centro
        val r = Rect().also { nodo.getBoundsInScreen(it) }
        gesto(r.exactCenterX(), r.exactCenterY())
    }

    private fun gesto(x: Float, y: Float) {
        val camino = Path().apply { moveTo(x, y) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(camino, 0, 60))
                .build(), null, null)
    }

    /** El elemento pulsable del menu de compartir que contiene ese texto. */
    private fun contenedor(raiz: AccessibilityNodeInfo,
                           coincide: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        buscar(raiz, coincide)
            ?.let { n -> generateSequence(n) { it.parent }.take(4).firstOrNull { it.isClickable } }

    private fun buscar(coincide: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        rootInActiveWindow?.let { buscar(it, coincide) }

    private fun buscar(raiz: AccessibilityNodeInfo,
                       coincide: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val pila = ArrayDeque(listOf(raiz))
        while (pila.isNotEmpty()) {
            val n = pila.removeFirst()
            if (coincide(n)) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { pila.addLast(it) }
        }
        return null
    }

    private fun pantalla(): Rect {
        val r = Rect()
        rootInActiveWindow?.getBoundsInScreen(r)
        if (r.isEmpty) {
            val m = resources.displayMetrics
            r.set(0, 0, m.widthPixels, m.heightPixels)
        }
        return r
    }

    companion object {
        private const val TAG = "rutina"
        private const val VER_TODOS = "Ver todos los registros"
        private const val MAX_FALLOS = 3
        /** Quien pinta el menu de compartir: Android 14+, y los anteriores. */
        private val MENUS = setOf("com.android.intentresolver", "android")
        /** El boton que despliega todas las apps. Va en el idioma del movil,
         *  que no tiene por que ser el de FitDays. */
        private val MAS = setOf("More", "Más")
        @Volatile private var instancia: FitdaysServicio? = null

        /** Lo llama el trabajo diario. Si el servicio esta apagado, no hace nada. */
        fun pedirExport() {
            instancia?.exportar() ?: Log.w(TAG, "El servicio de accesibilidad no esta activo")
        }
    }
}

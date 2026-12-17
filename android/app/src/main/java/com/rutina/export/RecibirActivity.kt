package com.rutina.export

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Destino del menu de compartir: aqui llega el Excel que exporta FitDays.
 *
 * FitDays 1.x escribia el fichero en Documents y habia que pedir permiso sobre
 * la carpeta y adivinar cual era el ultimo. La 2.0 ya no guarda nada: abre el
 * menu de compartir del sistema. Asi que la app se ofrece como destino y
 * recibe justo ese fichero, sin permisos de almacenamiento.
 *
 * De regalo, funciona a mano: desde FitDays, Exportar y elegir "Rutina
 * Export", sin el servicio de accesibilidad.
 *
 * Es translucida y se cierra sola. Se queda abierta mientras sube porque el
 * permiso de lectura sobre el fichero dura lo que dura la actividad.
 */
class RecibirActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = fichero(intent)
        lifecycleScope.launch {
            val resultado = runCatching {
                requireNotNull(uri) { "No ha llegado ningún fichero" }
                withContext(Dispatchers.IO) { Fitdays.recibir(applicationContext, uri) }
            }
            resultado.onFailure { Log.e("rutina", "FitDays FALLO: ${it.message}") }
            Fitdays.avisar(resultado)
            Toast.makeText(applicationContext,
                resultado.getOrElse { "FitDays: ${it.message}" }, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun fichero(i: Intent): Uri? = when (i.action) {
        Intent.ACTION_SEND ->
            IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
                ?.singleOrNull()
        else -> null
    }
}

package com.pmsc.music.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.pmsc.music.data.settings.DownloadNetwork

/** Decide si la red actual permite descargar según la opción elegida en Configuración. */
object NetworkPolicy {

    private enum class Kind { WIFI, MOBILE, NONE }

    private fun current(context: Context): Kind {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return Kind.NONE
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return Kind.NONE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return Kind.NONE
        return when {
            // Ethernet se trata como Wi-Fi (red sin consumo de datos móviles).
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Kind.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Kind.MOBILE
            // VPN u otros: se clasifica por si la red es de uso medido.
            else -> if (cm.isActiveNetworkMetered) Kind.MOBILE else Kind.WIFI
        }
    }

    fun allows(context: Context, mode: DownloadNetwork): Boolean = when (current(context)) {
        Kind.NONE -> false
        Kind.WIFI -> mode != DownloadNetwork.MOBILE_ONLY
        Kind.MOBILE -> mode != DownloadNetwork.WIFI_ONLY
    }

    /** Texto para la notificación / avisos cuando la descarga está en espera. */
    fun waitingReason(context: Context, mode: DownloadNetwork): String = when {
        current(context) == Kind.NONE -> "Sin conexión a internet"
        mode == DownloadNetwork.WIFI_ONLY -> "Esperando Wi-Fi (descarga solo con Wi-Fi)"
        mode == DownloadNetwork.MOBILE_ONLY -> "Esperando datos móviles (descarga solo con datos)"
        else -> "Esperando conexión"
    }
}

package fr.ynosnava.nova.nav

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import fr.ynosnava.nova.core.Compass

/** La boussole du téléphone. Allumée seulement quand la carte tourne avec vous. */
class Heading(context: Context, private val onChange: (Double) -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    private val m = FloatArray(9)
    private var angle: Double? = null
    private var told = -1000.0

    fun start() { sensor?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) } }
    fun stop() { sensors.unregisterListener(this) }

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(m, e.values)
        val raw = Compass.heading(m, display?.rotation ?: 0) ?: return
        // Le capteur vise le nord magnétique ; la carte, le nord géographique.
        val drift = LocationSource.fix.value?.let { GeomagneticField(it.at.lat.toFloat(), it.at.lon.toFloat(), 0f, System.currentTimeMillis()).declination.toDouble() } ?: 0.0
        val a = Compass.smooth(angle, (raw + drift + 360) % 360)
        angle = a
        if (kotlin.math.abs(Compass.turn(told, a)) > .7) { told = a; onChange(a) }
    }
    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
}

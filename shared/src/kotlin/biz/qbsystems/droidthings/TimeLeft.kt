package biz.qbsystems.droidthings

import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * Measures how long one step takes. The first step also loads the model, so it gives only
 * a first guess and is left out as soon as there is a second one. All times are in milliseconds.
 */
class StepClock(private var since: Long) {
    private var base = 0
    private var last = 0

    /** Null until the first step is done. */
    var perStep: Long? = null
        private set

    fun onStep(step: Int, now: Long) {
        when {
            step == 0 && last == 0 -> since = now
            // A second pass, at a higher resolution, counts from the start again.
            step < last -> {
                base = step
                since = now
                perStep = null
            }
            step > last -> {
                perStep = ((now - since) / (step - base)).coerceAtLeast(0)
                if (base == 0) {
                    base = step
                    since = now
                }
            }
        }
        last = step
    }
}

/** An exact time, such as "1 min 24 s". */
fun durationText(millis: Long): String {
    val seconds = (millis / 1000f).roundToLong().coerceAtLeast(1)
    return when {
        seconds < 60 -> "$seconds s"
        seconds < 3600 -> "${seconds / 60} min" + if (seconds % 60 > 0) " ${seconds % 60} s" else ""
        else -> "${seconds / 3600} h" + if (seconds / 60 % 60 > 0) " ${seconds / 60 % 60} min" else ""
    }
}

/** A guess, so it is rounded up to what is worth telling. */
fun aboutText(millis: Long): String {
    val seconds = millis / 1000.0
    val step = if (seconds <= 60) 5 else if (seconds <= 180) 10 else 60
    return durationText((ceil(seconds / step) * step * 1000).toLong())
}

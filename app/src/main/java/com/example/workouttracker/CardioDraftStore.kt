package com.example.workouttracker

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.time.Instant

internal class CardioDraftStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "completed-cardio.json"))

    fun save(state: CardioState): Boolean {
        val config = state.configuration ?: return false
        val end = state.finishedAt ?: return false
        val metrics = state.metrics
        val data = JSONObject().apply {
            put("type", config.type.name)
            put("mode", config.mode.name)
            put("stride", config.strideMeters)
            put("intervals", encodeIntervals(config.stages, state.currentStage))
            put("route", RouteCodec.encode(state.routes))
            put("end", end.toString())
            put("steps", metrics.steps)
            put("distance", metrics.distanceMeters)
            put("duration", metrics.durationSeconds)
            put("pace", metrics.paceMinPerKm)
            put("speed", metrics.speedKmPerH)
            put("cadence", metrics.cadenceSpm)
            put("calories", metrics.caloriesBurned)
            put("walkingSteps", state.walkingSteps)
            put("runningMeters", state.runningMeters)
        }
        var output: java.io.FileOutputStream? = null
        return try {
            output = file.startWrite()
            output.write(data.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
            true
        } catch (error: Exception) {
            output?.let(file::failWrite)
            Log.w("CardioDraftStore", "Could not retain completed workout", error)
            false
        }
    }

    fun load(): CardioState? = try {
        val data = JSONObject(file.readFully().toString(Charsets.UTF_8))
        val (stages, completed) = decodeIntervals(data.getString("intervals"))
        CardioState(
            configuration = CardioConfiguration(
                CardioWorkoutType.valueOf(data.getString("type")),
                WorkoutMode.valueOf(data.getString("mode")),
                data.optDouble("stride").takeIf { it.isFinite() },
                stages
            ),
            metrics = CardioMetrics(
                steps = data.getInt("steps"),
                distanceMeters = data.getDouble("distance"),
                durationSeconds = data.getLong("duration"),
                paceMinPerKm = data.getDouble("pace"),
                speedKmPerH = data.getDouble("speed"),
                cadenceSpm = data.getInt("cadence"),
                caloriesBurned = data.getDouble("calories")
            ),
            routes = RouteCodec.decode(data.getString("route")),
            currentStage = completed,
            walkingSteps = data.getInt("walkingSteps"),
            runningMeters = data.getDouble("runningMeters"),
            finishedAt = Instant.parse(data.getString("end"))
        )
    } catch (_: FileNotFoundException) {
        null
    } catch (error: Exception) {
        Log.w("CardioDraftStore", "Could not reopen completed workout", error)
        null
    }

    fun clear() = file.delete()
}

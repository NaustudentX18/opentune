package app.opentune.studio.project

import app.opentune.studio.audio.core.Effect
import app.opentune.studio.audio.core.EffectChain
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Project JSON store.
 *
 * Version 2 schema: version, name, sampleRate, master settings, tracks with
 * id/name/sourceFile/gainDb/pan/muted/solo/imported/chain. Version 1 files
 * (name + tracks[].{name, sourceFile, chain}) load through the same tolerant
 * path with defaults for every missing field. Unknown effect types are
 * skipped so a file from a newer build still opens.
 */
object ProjectStore {
    fun save(project: Project, file: File) {
        val obj = JSONObject()
        obj.put("version", Project.CURRENT_VERSION)
        obj.put("name", project.name)
        obj.put("sampleRate", project.sampleRate)
        obj.put("master", masterToJson(project.master))
        val arr = JSONArray()
        for (t in project.tracks) {
            val tobj = JSONObject()
            tobj.put("id", t.id)
            tobj.put("name", t.name)
            tobj.put("sourceFile", t.sourceFile)
            tobj.put("gainDb", t.gainDb)
            tobj.put("pan", t.pan)
            tobj.put("muted", t.muted)
            tobj.put("solo", t.solo)
            tobj.put("imported", t.imported)
            tobj.put("trimStartMs", t.trimStartMs)
            tobj.put("trimEndMs", t.trimEndMs)
            tobj.put("fadeInMs", t.fadeInMs)
            tobj.put("fadeOutMs", t.fadeOutMs)
            tobj.put("offsetMs", t.offsetMs)
            tobj.put("normalize", t.normalize)
            tobj.put("chain", chainToJson(t.chain))
            arr.put(tobj)
        }
        obj.put("tracks", arr)
        project.projectFile?.let { obj.put("projectFile", it) }
        val parent = file.parentFile
        parent?.mkdirs()
        val tmp = File(parent ?: File("."), file.name + ".tmp")
        tmp.writeText(obj.toString(2))
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun load(file: File): Project {
        val obj = JSONObject(file.readText())
        val name = obj.optString("name", "Untitled").ifEmpty { "Untitled" }
        val sampleRate = obj.optInt("sampleRate", 44100).let { if (it > 0) it else 44100 }
        val master = obj.optJSONObject("master")?.let { masterFromJson(it) } ?: MasterSettings()
        val arr = obj.optJSONArray("tracks") ?: JSONArray()
        val tracks = (0 until arr.length()).mapNotNull { i ->
            val t = arr.optJSONObject(i) ?: return@mapNotNull null
            val source = t.optString("sourceFile", "")
            if (source.isEmpty()) return@mapNotNull null
            val chain = t.optJSONObject("chain")?.let { jsonToChain(it) } ?: EffectChain.EMPTY
            val trackName = t.optString("name", "").ifEmpty { File(source).nameWithoutExtension }
            ProjectTrack(
                id = t.optString("id", "").ifEmpty { ProjectTrack.newId() },
                name = trackName,
                sourceFile = source,
                gainDb = t.optDouble("gainDb", 0.0),
                pan = t.optDouble("pan", 0.0),
                muted = t.optBoolean("muted", false),
                solo = t.optBoolean("solo", false),
                chain = chain,
                imported = t.optBoolean("imported", false),
                trimStartMs = t.optLong("trimStartMs", 0L),
                trimEndMs = t.optLong("trimEndMs", 0L),
                fadeInMs = t.optInt("fadeInMs", 0),
                fadeOutMs = t.optInt("fadeOutMs", 0),
                offsetMs = t.optLong("offsetMs", 0L),
                normalize = t.optBoolean("normalize", false),
            )
        }
        val projectFile = obj.optString("projectFile", "").ifEmpty { null }
        return Project(name, tracks, master, sampleRate, projectFile)
    }

    /**
     * Rewrite every track whose sourceFile equals [oldPath] to [newPath] in
     * the project JSONs under [projectsDir] (e.g. after a take was renamed).
     * Returns the number of project files updated.
     */
    fun relinkSource(projectsDir: File, oldPath: String, newPath: String): Int {
        val files = projectsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return 0
        var updated = 0
        for (file in files) {
            val project = runCatching { load(file) }.getOrNull() ?: continue
            if (project.tracks.none { it.sourceFile == oldPath }) continue
            val fixed = project.copy(
                tracks = project.tracks.map {
                    if (it.sourceFile == oldPath) it.copy(sourceFile = newPath) else it
                },
            )
            if (runCatching { save(fixed, file) }.isSuccess) updated++
        }
        return updated
    }

    private fun masterToJson(m: MasterSettings): JSONObject = JSONObject().apply {
        put("enabled", m.enabled)
        put("compThresholdDb", m.compThresholdDb)
        put("compRatio", m.compRatio)
        put("limiterCeilingDb", m.limiterCeilingDb)
        put("eqBassDb", m.eqBassDb)
        put("eqMidDb", m.eqMidDb)
        put("eqTrebleDb", m.eqTrebleDb)
        put("outputGainDb", m.outputGainDb)
    }

    private fun masterFromJson(obj: JSONObject): MasterSettings = MasterSettings(
        enabled = obj.optBoolean("enabled", true),
        compThresholdDb = obj.optDouble("compThresholdDb", -12.0),
        compRatio = obj.optDouble("compRatio", 2.0),
        limiterCeilingDb = obj.optDouble("limiterCeilingDb", -1.0),
        eqBassDb = obj.optDouble("eqBassDb", 0.0),
        eqMidDb = obj.optDouble("eqMidDb", 0.0),
        eqTrebleDb = obj.optDouble("eqTrebleDb", 0.0),
        outputGainDb = obj.optDouble("outputGainDb", 0.0),
    )

    private fun chainToJson(chain: EffectChain): JSONObject {
        val arr = JSONArray()
        for (e in chain.effects) arr.put(effectToJson(e))
        return JSONObject().put("effects", arr)
    }

    private fun jsonToChain(obj: JSONObject): EffectChain {
        val arr = obj.optJSONArray("effects") ?: return EffectChain.EMPTY
        val effects = (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { jsonToEffect(it) }
        }
        return EffectChain(effects)
    }

    private fun effectToJson(e: Effect): JSONObject = JSONObject().apply {
        when (e) {
            is Effect.PitchShift -> { put("type", "pitchShift"); put("semitones", e.semitones) }
            is Effect.TimeStretch -> { put("type", "timeStretch"); put("factor", e.factor) }
            is Effect.Reverb -> { put("type", "reverb"); put("wet", e.wet.toDouble()); put("decaySeconds", e.decaySeconds.toDouble()) }
            is Effect.Compressor -> {
                put("type", "compressor")
                put("thresholdDb", e.thresholdDb); put("ratio", e.ratio)
                put("attackMs", e.attackMs); put("releaseMs", e.releaseMs)
            }
            is Effect.Equalizer -> {
                put("type", "equalizer")
                put("gainsDb", JSONArray(e.gainsDb))
                put("frequenciesHz", JSONArray(e.frequenciesHz))
                put("qFactors", JSONArray(e.qFactors))
            }
            is Effect.Limiter -> { put("type", "limiter"); put("ceilingDb", e.ceilingDb) }
            is Effect.Gain -> { put("type", "gain"); put("gainDb", e.gainDb) }
        }
    }

    /** Returns null for unknown effect types (forward compatibility). */
    private fun jsonToEffect(obj: JSONObject): Effect? = when (obj.optString("type", "")) {
        "pitchShift" -> Effect.PitchShift(obj.optDouble("semitones", 0.0))
        "timeStretch" -> Effect.TimeStretch(obj.optDouble("factor", 1.0))
        "reverb" -> Effect.Reverb(obj.optDouble("wet", 0.0).toFloat(), obj.optDouble("decaySeconds", 1.0).toFloat())
        "compressor" -> Effect.Compressor(
            obj.optDouble("thresholdDb", -12.0), obj.optDouble("ratio", 2.0),
            obj.optDouble("attackMs", 10.0), obj.optDouble("releaseMs", 100.0),
        )
        "equalizer" -> {
            val gains = obj.optJSONArray("gainsDb")
            val freqs = obj.optJSONArray("frequenciesHz")
            val qs = obj.optJSONArray("qFactors")
            Effect.Equalizer(
                (0 until (gains?.length() ?: 0)).map { gains!!.optDouble(it, 0.0) },
                (0 until (freqs?.length() ?: 0)).map { freqs!!.optDouble(it, 1000.0) },
                (0 until (qs?.length() ?: 0)).map { qs!!.optDouble(it, 0.707) },
            )
        }
        "limiter" -> Effect.Limiter(obj.optDouble("ceilingDb", -1.0))
        "gain" -> Effect.Gain(obj.optDouble("gainDb", 0.0))
        else -> null
    }
}

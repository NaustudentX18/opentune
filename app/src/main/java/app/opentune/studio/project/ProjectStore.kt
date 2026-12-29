package app.opentune.studio.project

import app.opentune.studio.audio.core.Effect
import app.opentune.studio.audio.core.EffectChain
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Project = list of tracks, each with a name, source file, and effect chain. */
data class ProjectTrack(val name: String, val sourceFile: String, val chain: EffectChain)
data class Project(val name: String, val tracks: List<ProjectTrack>)

object ProjectStore {
    fun save(project: Project, file: File) {
        val obj = JSONObject()
        obj.put("name", project.name)
        val arr = JSONArray()
        for (t in project.tracks) {
            val tobj = JSONObject()
            tobj.put("name", t.name)
            tobj.put("sourceFile", t.sourceFile)
            tobj.put("chain", chainToJson(t.chain))
            arr.put(tobj)
        }
        obj.put("tracks", arr)
        file.writeText(obj.toString(2))
    }

    fun load(file: File): Project {
        val obj = JSONObject(file.readText())
        val name = obj.getString("name")
        val arr = obj.getJSONArray("tracks")
        val tracks = (0 until arr.length()).map { i ->
            val tobj = arr.getJSONObject(i)
            ProjectTrack(tobj.getString("name"), tobj.getString("sourceFile"), jsonToChain(tobj.getJSONObject("chain")))
        }
        return Project(name, tracks)
    }

    private fun chainToJson(chain: EffectChain): JSONObject {
        val obj = JSONObject()
        val arr = JSONArray()
        for (e in chain.effects) arr.put(effectToJson(e))
        obj.put("effects", arr)
        return obj
    }

    private fun jsonToChain(obj: JSONObject): EffectChain {
        val arr = obj.getJSONArray("effects")
        val effects = (0 until arr.length()).map { i -> jsonToEffect(arr.getJSONObject(i)) }
        return EffectChain(effects)
    }

    private fun effectToJson(e: Effect): JSONObject {
        val obj = JSONObject()
        when (e) {
            is Effect.PitchShift -> { obj.put("type", "pitchShift"); obj.put("semitones", e.semitones) }
            is Effect.TimeStretch -> { obj.put("type", "timeStretch"); obj.put("factor", e.factor) }
            is Effect.Reverb -> { obj.put("type", "reverb"); obj.put("wet", e.wet.toDouble()); obj.put("decaySeconds", e.decaySeconds.toDouble()) }
            is Effect.Compressor -> { obj.put("type", "compressor"); obj.put("thresholdDb", e.thresholdDb); obj.put("ratio", e.ratio); obj.put("attackMs", e.attackMs); obj.put("releaseMs", e.releaseMs) }
            is Effect.Equalizer -> { obj.put("type", "equalizer"); obj.put("gainsDb", JSONArray(e.gainsDb)); obj.put("frequenciesHz", JSONArray(e.frequenciesHz)); obj.put("qFactors", JSONArray(e.qFactors)) }
            is Effect.Limiter -> { obj.put("type", "limiter"); obj.put("ceilingDb", e.ceilingDb) }
        }
        return obj
    }

    private fun jsonToEffect(obj: JSONObject): Effect = when (obj.getString("type")) {
        "pitchShift" -> Effect.PitchShift(obj.getDouble("semitones"))
        "timeStretch" -> Effect.TimeStretch(obj.getDouble("factor"))
        "reverb" -> Effect.Reverb(obj.getDouble("wet").toFloat(), obj.getDouble("decaySeconds").toFloat())
        "compressor" -> Effect.Compressor(obj.getDouble("thresholdDb"), obj.getDouble("ratio"), obj.getDouble("attackMs"), obj.getDouble("releaseMs"))
        "equalizer" -> Effect.Equalizer(
            (0 until obj.getJSONArray("gainsDb").length()).map { obj.getJSONArray("gainsDb").getDouble(it) },
            (0 until obj.getJSONArray("frequenciesHz").length()).map { obj.getJSONArray("frequenciesHz").getDouble(it) },
            (0 until obj.getJSONArray("qFactors").length()).map { obj.getJSONArray("qFactors").getDouble(it) }
        )
        "limiter" -> Effect.Limiter(obj.getDouble("ceilingDb"))
        else -> throw IllegalArgumentException("Unknown effect type: ${obj.getString("type")}")
    }
}
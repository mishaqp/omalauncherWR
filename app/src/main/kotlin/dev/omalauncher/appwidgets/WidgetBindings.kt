package dev.omalauncher.appwidgets

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.validWidgetSlot
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal enum class BindingStage { Bind, Configure, Ready }

internal data class WidgetBinding(
    val key: String,
    val provider: String,
    val profile: Long,
    val id: Int,
) {
    fun matches(item: AndroidWidgetItem) = key == item.key && provider == item.provider && profile == item.profile
}

internal data class BindingAttempt(
    val item: AndroidWidgetItem,
    val id: Int,
    val request: Int,
    val stage: BindingStage,
    val planned: Boolean = false,
) {
    val binding get() = WidgetBinding(item.key, item.provider, item.profile, id)
    fun accepts(returnedId: Int?) = returnedId == null || returnedId == id
}

internal class WidgetBindings(private val file: File) {
    private data class State(
        val bindings: Map<String, WidgetBinding> = emptyMap(),
        val pending: BindingAttempt? = null,
        val nextRequest: Int = FIRST_REQUEST,
    )

    private var state = if (file.exists()) runCatching { read() }.getOrNull() else State()
    val readable get() = state != null
    val pending get() = state?.pending
    val ready get() = pending?.takeIf { it.stage == BindingStage.Ready }?.item
    val ids get() = state?.bindings.orEmpty().values.mapTo(mutableSetOf()) { it.id }.also { ids -> pending?.let { ids.add(it.id) } }

    fun id(item: AndroidWidgetItem): Int? = state?.bindings?.get(item.key)?.takeIf { it.matches(item) }?.id

    fun begin(item: AndroidWidgetItem, id: Int, planned: Boolean = false): BindingAttempt {
        val current = checkNotNull(state)
        check(item.valid() && current.pending == null && id > 0 && id !in ids)
        check(!planned || item.key !in current.bindings)
        return request(current, BindingAttempt(item, id, current.nextRequest, BindingStage.Bind, planned))
    }

    fun configure(): BindingAttempt {
        val current = checkNotNull(state)
        val attempt = checkNotNull(current.pending)
        check(attempt.stage == BindingStage.Bind)
        return request(current, attempt.copy(request = current.nextRequest, stage = BindingStage.Configure))
    }

    private fun request(current: State, attempt: BindingAttempt): BindingAttempt {
        val next = if (attempt.request == LAST_REQUEST) FIRST_REQUEST else attempt.request + 1
        save(current.copy(pending = attempt, nextRequest = next))
        return attempt
    }

    fun awaiting(request: Int): BindingAttempt? = pending?.takeIf { it.stage != BindingStage.Ready && it.request == request }

    fun finish(): Int? {
        val current = checkNotNull(state)
        val attempt = checkNotNull(current.pending)
        check(attempt.stage != BindingStage.Ready)
        val binding = attempt.binding
        save(current.copy(bindings = current.bindings + (binding.key to binding), pending = if (attempt.planned) null else attempt.copy(stage = BindingStage.Ready)))
        return current.bindings[binding.key]?.id
    }

    fun discard(binding: WidgetBinding): Int? {
        val current = state ?: return null
        if (current.bindings[binding.key] != binding || current.pending?.item?.key == binding.key) return null
        save(current.copy(bindings = current.bindings - binding.key))
        return binding.id
    }

    fun cancel(): Int? {
        val current = state ?: return null
        val attempt = current.pending ?: return null
        if (attempt.stage == BindingStage.Ready) return null
        save(current.copy(pending = null))
        return attempt.id
    }

    fun consume() {
        val current = state ?: return
        if (current.pending?.stage == BindingStage.Ready) save(current.copy(pending = null))
    }

    fun hasUnusedBindings(keys: Set<String>) = state?.bindings?.keys?.any { it !in keys } == true

    fun retain(keys: Set<String>): Set<Int> {
        val current = state ?: return emptySet()
        val removed = current.bindings.values.filter { it.key !in keys && it.key != current.pending?.item?.key }
        if (removed.isEmpty()) return emptySet()
        save(current.copy(bindings = current.bindings - removed.map { it.key }.toSet()))
        return removed.mapTo(mutableSetOf()) { it.id }
    }

    private fun read(): State {
        val data = requireNotNull(Versioned.readFile(file, VERSION))
        val entries = data.getJSONArray("bindings")
        val bindings = mutableMapOf<String, WidgetBinding>()
        val used = mutableSetOf<Int>()
        for (i in 0 until entries.length()) {
            val binding = entry(entries.getJSONObject(i))
            require(used.add(binding.id) && bindings.put(binding.key, binding) == null)
        }
        val pending = if (data.has("pending")) {
            val row = data.getJSONObject("pending")
            val binding = entry(row)
            val item = AndroidWidgetItem(
                binding.key, binding.provider, binding.profile, row.getInt("page"),
                row.getInt("w") to row.getInt("h"), row.getInt("minW") to row.getInt("minH"),
            )
            require(item.valid())
            val stage = BindingStage.valueOf(row.getString("stage"))
            if (stage == BindingStage.Ready) require(bindings[binding.key] == binding) else require(binding.id !in used)
            val planned = row.optBoolean("planned", false)
            require(!planned || stage != BindingStage.Ready && binding.key !in bindings)
            BindingAttempt(item, binding.id, row.getInt("request").also { require(it in FIRST_REQUEST..LAST_REQUEST) }, stage, planned)
        } else null
        return State(bindings, pending, data.getInt("next").also { require(it in FIRST_REQUEST..LAST_REQUEST) })
    }

    private fun entry(row: JSONObject) =
        WidgetBinding(row.getString("key"), row.getString("provider"), row.getLong("profile"), row.getInt("id")).also {
            require(it.id > 0 && validWidgetSlot(it.key, it.provider, it.profile))
        }

    private fun json(binding: WidgetBinding) = JSONObject()
        .put("key", binding.key).put("provider", binding.provider).put("profile", binding.profile).put("id", binding.id)

    private fun save(next: State) {
        val data = JSONObject().put("next", next.nextRequest).put("bindings", JSONArray(next.bindings.values.map(::json)))
        next.pending?.let { p ->
            val item = p.item
            data.put(
                "pending",
                json(p.binding).put("page", item.page).put("w", item.size.first).put("h", item.size.second)
                    .put("minW", item.minSize.first).put("minH", item.minSize.second)
                    .put("request", p.request).put("stage", p.stage.name).put("planned", p.planned),
            )
        }
        Versioned.writeFile(file, VERSION, data)
        state = next
    }

    private companion object {
        const val VERSION = 1
        const val FIRST_REQUEST = 21000
        const val LAST_REQUEST = 59999
    }
}

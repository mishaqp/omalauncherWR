package dev.omalauncher.eta.vendor

import dev.omalauncher.eta.ANDROID_ACTION
import dev.omalauncher.eta.ANDROID_READ
import dev.omalauncher.eta.ETA_PLAN
import dev.omalauncher.eta.EtaToolResult
import org.json.JSONObject

internal class AgentFollowThrough {
    private var done = 0
    private var open = 0
    private var checkedAt = -1
    private var checks = 0
    private var stopped = false
    private var needsFrame = false
    private var requestedFrame = false

    fun redirect() {
        needsFrame = false
        open = 0
        done = 0
    }

    fun observe(name: String, args: JSONObject?, result: EtaToolResult, code: String?, payload: JSONObject?) {
        if (name == ANDROID_ACTION && code == null && !result.outcomeUnknown &&
            payload?.optString("status") == "not_dispatched" && payload.optString("reason") == "screen_changed") {
            needsFrame = true
            return
        }
        if (name == ANDROID_READ || name == ANDROID_ACTION) needsFrame = false
        if (result.outcomeUnknown || result.isError || code != null) {
            stopped = true
            return
        }
        if (name == ETA_PLAN && args != null) {
            done = args.optJSONArray("completed")?.length() ?: 0
            open = (args.optJSONArray("pending")?.length() ?: 0) + if (args.has("in_progress")) 1 else 0
        }
    }

    fun checkpoint(): String? {
        if (stopped || checks >= 3) return null
        if (needsFrame) {
            if (requestedFrame) return null
            requestedFrame = true
            checks++
            return "Android reported a changed screen before dispatch. If the task is still authorized, " +
                "use android_screen_read for a fresh frame and re-evaluate the target. " +
                "Never replay the old action or use stale coordinates. Stop if blocked or if confirmation is needed."
        }
        if (open == 0 || done <= checkedAt) return null
        checkedAt = done
        checks++
        return "Review the original request and the latest user corrections. Your last plan has $open open steps. " +
            "Check actual tool results. Continue remaining authorized work only if safe. " +
            "Do not repeat changes, override a refusal or infer permissions from the plan. " +
            "Update eta_plan for verified progress. If the previous response identifies a blocker or needs user input, stop without taking actions and state what remains."
    }
}

package com.deadshot.ai.core.device

enum class DeviceOwnerCommand {
    BACK,
    HOME,
    RECENTS,
    NOTIFICATIONS,
    QUICK_SETTINGS,
    INSPECT_SCREEN,
    OPEN_SETTINGS,
    OPEN_CAMERA,
    OPEN_PHONE,
    OPEN_GALLERY,
    OPEN_FILES
}

/**
 * Exact, owner-authored command allowlist. It intentionally does not infer
 * device actions from ordinary questions, quoted text or model-generated plans.
 */
object DeviceOwnerCommandParser {
    private val aliases = mapOf(
        DeviceOwnerCommand.BACK to setOf(
            "deadshot go back", "deadshot press back", "deadshot back", "phone: back",
            "ডেডশট পিছনে যাও", "ডেডশট ব্যাক"
        ),
        DeviceOwnerCommand.HOME to setOf(
            "deadshot go home", "deadshot home screen", "phone: home",
            "ডেডশট হোমে যাও", "ডেডশট হোম স্ক্রিনে যাও"
        ),
        DeviceOwnerCommand.RECENTS to setOf(
            "deadshot open recents", "deadshot open recent apps", "phone: recents",
            "ডেডশট রিসেন্ট অ্যাপস খোলো", "ডেডশট সাম্প্রতিক অ্যাপ খোলো"
        ),
        DeviceOwnerCommand.NOTIFICATIONS to setOf(
            "deadshot open notifications", "deadshot show notifications", "phone: notifications",
            "ডেডশট নোটিফিকেশন খোলো", "ডেডশট নোটিফিকেশন দেখাও"
        ),
        DeviceOwnerCommand.QUICK_SETTINGS to setOf(
            "deadshot open quick settings", "phone: quick settings",
            "ডেডশট কুইক সেটিংস খোলো"
        ),
        DeviceOwnerCommand.INSPECT_SCREEN to setOf(
            "deadshot inspect screen", "deadshot read current screen", "phone: inspect screen",
            "ডেডশট স্ক্রিন দেখো", "ডেডশট স্ক্রিনে কী আছে বলো", "ডেডশট বর্তমান স্ক্রিন পড়ো"
        )
,
        DeviceOwnerCommand.OPEN_SETTINGS to setOf(
            "deadshot open settings", "phone: settings", "ডেডশট সেটিংস খোলো", "ডেডশট সেটিংস খুলে দাও"
        ),
        DeviceOwnerCommand.OPEN_CAMERA to setOf(
            "deadshot open camera", "phone: camera", "ডেডশট ক্যামেরা খোলো", "ডেডশট ক্যামেরা খুলে দাও"
        ),
        DeviceOwnerCommand.OPEN_PHONE to setOf(
            "deadshot open phone", "deadshot open dialer", "phone: dialer", "ডেডশট ফোন খোলো", "ডেডশট ডায়ালার খোলো"
        ),
        DeviceOwnerCommand.OPEN_GALLERY to setOf(
            "deadshot open gallery", "phone: gallery", "ডেডশট গ্যালারি খোলো"
        ),
        DeviceOwnerCommand.OPEN_FILES to setOf(
            "deadshot open files", "deadshot open file picker", "phone: files", "ডেডশট ফাইলস খোলো", "ডেডশট ফাইল ম্যানেজার খোলো"
        )
    )

    // Called only after the dedicated wake-word detector has fired.
    private val postWakeAliases = mapOf(
        DeviceOwnerCommand.BACK to setOf("back", "go back", "press back", "পিছনে যাও", "ব্যাক"),
        DeviceOwnerCommand.HOME to setOf("home", "go home", "home screen", "হোমে যাও", "হোম স্ক্রিনে যাও"),
        DeviceOwnerCommand.RECENTS to setOf("recents", "open recents", "open recent apps", "রিসেন্ট অ্যাপস খোলো", "সাম্প্রতিক অ্যাপ খোলো"),
        DeviceOwnerCommand.NOTIFICATIONS to setOf("notifications", "open notifications", "show notifications", "নোটিফিকেশন খোলো", "নোটিফিকেশন দেখাও"),
        DeviceOwnerCommand.QUICK_SETTINGS to setOf("quick settings", "open quick settings", "কুইক সেটিংস খোলো"),
        DeviceOwnerCommand.INSPECT_SCREEN to setOf("inspect screen", "read current screen", "what is on my screen", "স্ক্রিন দেখো", "স্ক্রিনে কী আছে বলো", "বর্তমান স্ক্রিন পড়ো")
,
        DeviceOwnerCommand.OPEN_SETTINGS to setOf("open settings", "settings", "সেটিংস খোলো", "সেটিংস খুলে দাও"),
        DeviceOwnerCommand.OPEN_CAMERA to setOf("open camera", "camera", "ক্যামেরা খোলো", "ক্যামেরা খুলে দাও"),
        DeviceOwnerCommand.OPEN_PHONE to setOf("open phone", "open dialer", "dialer", "ফোন খোলো", "ডায়ালার খোলো"),
        DeviceOwnerCommand.OPEN_GALLERY to setOf("open gallery", "gallery", "গ্যালারি খোলো"),
        DeviceOwnerCommand.OPEN_FILES to setOf("open files", "open file picker", "files", "ফাইলস খোলো", "ফাইল ম্যানেজার খোলো")
    )

    fun parse(ownerMessage: String): DeviceOwnerCommand? {
        val normalized = normalize(ownerMessage)
        return aliases.entries.firstOrNull { normalized in it.value }?.key
    }

    /** Exact allowlist for the utterance captured after a verified wake phrase. */
    fun parseAfterWake(commandUtterance: String): DeviceOwnerCommand? {
        var normalized = normalize(commandUtterance)
        // Some ASR engines retain the tail/full wake phrase in the command transcript.
        // Accept only an exact allowlisted command after that one leading wake token.
        normalized = normalized.replace(Regex("^(deadshot|ডেডশট)\\s+"), "").trim()
        return postWakeAliases.entries.firstOrNull { normalized in it.value }?.key
    }

    private fun normalize(value: String): String = value
        .lowercase()
        .replace(Regex("\\s+"), " ")
        .replace(Regex("^(deadshot|ডেডশট)[,،]+\\s*")) { match -> match.groupValues[1] + " " }
        .trim()
        .trimEnd('.', '!', '?', '।')
}

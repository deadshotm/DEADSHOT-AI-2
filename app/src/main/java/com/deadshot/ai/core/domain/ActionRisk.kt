package com.deadshot.ai.core.domain

enum class ActionRisk { ROUTINE_REVERSIBLE, SENSITIVE_EXTERNAL, DESTRUCTIVE_OR_IRREVERSIBLE, UNKNOWN }

enum class ActionKind {
    OPEN_APP, NAVIGATE_UI, SCROLL_OR_SEARCH, CREATE_LOCAL_DRAFT, EDIT_LOCAL_DRAFT, READ_LOCAL_FILE,
    SEND_MESSAGE, PUBLISH_CONTENT, PURCHASE_OR_TRANSFER, CHANGE_ACCOUNT_SECURITY,
    SHARE_PRIVATE_DATA, DELETE_OR_OVERWRITE_DATA, INSTALL_CODE_OR_APP, GRANT_PERMISSION, UNKNOWN
}

data class ApprovalDecision(val required: Boolean, val risk: ActionRisk, val reason: String)

object ActionRiskPolicy {
    fun classify(kind: ActionKind): ActionRisk = when (kind) {
        ActionKind.OPEN_APP, ActionKind.NAVIGATE_UI, ActionKind.SCROLL_OR_SEARCH,
        ActionKind.CREATE_LOCAL_DRAFT, ActionKind.EDIT_LOCAL_DRAFT, ActionKind.READ_LOCAL_FILE ->
            ActionRisk.ROUTINE_REVERSIBLE
        ActionKind.SEND_MESSAGE, ActionKind.PUBLISH_CONTENT, ActionKind.PURCHASE_OR_TRANSFER,
        ActionKind.CHANGE_ACCOUNT_SECURITY, ActionKind.SHARE_PRIVATE_DATA, ActionKind.GRANT_PERMISSION ->
            ActionRisk.SENSITIVE_EXTERNAL
        ActionKind.DELETE_OR_OVERWRITE_DATA, ActionKind.INSTALL_CODE_OR_APP ->
            ActionRisk.DESTRUCTIVE_OR_IRREVERSIBLE
        ActionKind.UNKNOWN -> ActionRisk.UNKNOWN
    }

    fun decision(kind: ActionKind): ApprovalDecision = when (val risk = classify(kind)) {
        ActionRisk.ROUTINE_REVERSIBLE ->
            ApprovalDecision(false, risk, "Routine reversible action; only within already granted permissions.")
        ActionRisk.SENSITIVE_EXTERNAL ->
            ApprovalDecision(true, risk, "Owner approval required before a sensitive or external action.")
        ActionRisk.DESTRUCTIVE_OR_IRREVERSIBLE ->
            ApprovalDecision(true, risk, "Explicit owner approval required before a destructive or irreversible action.")
        ActionRisk.UNKNOWN ->
            ApprovalDecision(true, risk, "Unknown actions fail closed and require owner review.")
    }
}

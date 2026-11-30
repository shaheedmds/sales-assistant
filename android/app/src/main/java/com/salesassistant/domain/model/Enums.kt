package com.salesassistant.domain.model

enum class CustomerStatus(val label: String) { NEW("New"), ACTIVE("Active"), FOLLOW_UP("Follow-up pending"), CONVERTED("Converted"), LOST("Lost") }
enum class CustomerSource { MANUAL, CONTACT, PROVISIONAL, DEMO }
enum class CallType(val label: String) { INCOMING("Incoming"), OUTGOING("Outgoing"), MISSED("Missed"), REJECTED("Rejected"), UNKNOWN("Unknown") }
enum class CallStatus { ANSWERED, MISSED, REJECTED, UNKNOWN }
enum class CallSource { CALL_LOG, SCREENING, RECORDING, MANUAL, DEMO }
enum class ProcessingStatus(val label: String) {
    NONE("Not analysed"), QUEUED("Queued"), UPLOADING("Uploading"), PROCESSING("Analysing"),
    NEEDS_INPUT("Needs your input"), COMPLETED("Analysed"), FAILED("Failed")
}
enum class RecordingMatchStatus(val label: String) { UNMATCHED("Not matched"), AUTO("Auto-matched"), NEEDS_REVIEW("Needs review"), MANUAL("Matched by you") }
enum class RecordingStatus(val label: String) {
    IMPORTED("Imported"), UPLOADING("Uploading"), UPLOADED("Uploaded"), PROCESSING("Processing"),
    COMPLETED("Processed"), FAILED("Failed"), UNSUPPORTED("Unsupported"), MISSING("File missing")
}
enum class RecordingOrigin { FOLDER_SCAN, MANUAL_PICK, SHARE }
enum class Sentiment { POSITIVE, NEUTRAL, NEGATIVE, MIXED, UNKNOWN }
enum class BuyingIntent { HIGH, MEDIUM, LOW, UNCLEAR }
enum class ActionPriority(val rank: Int, val label: String) { CRITICAL(0, "Critical"), HIGH(1, "High"), MEDIUM(2, "Medium"), LOW(3, "Low") }
enum class ActionStatus(val label: String) {
    SUGGESTED("Suggested"), ACCEPTED("Accepted"), SCHEDULED("Scheduled"), COMPLETED("Completed"), DISMISSED("Dismissed"), SNOOZED("Snoozed");
    val isOpen: Boolean get() = this == SUGGESTED || this == ACCEPTED || this == SCHEDULED || this == SNOOZED
}
enum class ActionSourceType(val label: String) {
    CUSTOMER_COMMITMENT("Customer asked"), SALESPERSON_COMMITMENT("You promised"), AI_SUGGESTION("Suggested"), MANUAL("Added by you")
}
enum class ActionType { CALL, SEND_QUOTE, MEETING, DEMO, MESSAGE, EMAIL, TASK, OTHER }
enum class ReminderStatus { SCHEDULED, FIRED, SNOOZED, COMPLETED, CANCELLED }
enum class FeedbackType { ACCEPTED, REJECTED, EDITED, COMPLETED, SNOOZED }
enum class InteractionType(val label: String) {
    INCOMING_CALL("Incoming call"), OUTGOING_CALL("Outgoing call"), MISSED_CALL("Missed call"),
    RECORDING_IMPORTED("Recording imported"), AI_SUMMARY("Call analysed"), NOTE("Note"),
    TASK_CREATED("Task created"), TASK_COMPLETED("Task completed"), MEETING_SCHEDULED("Meeting scheduled")
}
enum class MemoryValidity { ACTIVE, SUPERSEDED, CONFLICTING, REJECTED }

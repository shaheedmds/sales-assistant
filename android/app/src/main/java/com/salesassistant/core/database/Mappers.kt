package com.salesassistant.core.database

import com.salesassistant.core.common.PhoneNumbers
import com.salesassistant.domain.model.Call
import com.salesassistant.domain.model.Customer
import com.salesassistant.domain.model.Draft
import com.salesassistant.domain.model.Interaction
import com.salesassistant.domain.model.MemoryFact
import com.salesassistant.domain.model.Recording
import com.salesassistant.domain.model.Reminder
import com.salesassistant.domain.model.SalesAction
import com.salesassistant.domain.model.Transcript

fun CustomerEntity.toDomain() = Customer(
    id, name, phoneNumber, email, company, address, location, customerType, status, productsOfInterest,
    budget, purchaseTimeline, notes, source, isDemo, lastInteractionAt, nextFollowUpAt, createdAt, updatedAt,
)

fun Customer.toEntity(syncedAt: Long? = null) = CustomerEntity(
    id = id, name = name, phoneNumber = phoneNumber, phoneNormalized = PhoneNumbers.normalize(phoneNumber),
    email = email, company = company, address = address, location = location, customerType = customerType,
    status = status, productsOfInterest = productsOfInterest, budget = budget, purchaseTimeline = purchaseTimeline,
    notes = notes, source = source, isDemo = isDemo, lastInteractionAt = lastInteractionAt,
    nextFollowUpAt = nextFollowUpAt, createdAt = createdAt, updatedAt = updatedAt, syncedAt = syncedAt,
)

fun CallEntity.toDomain() = Call(id, customerId, phoneNumber, callType, callStatus, startTime, endTime, durationSec, source, recordingId, processingStatus, isDemo, createdAt)

fun RecordingEntity.toDomain() = Recording(
    id, callId, localUri, isAppCopy, fileName, format, mimeType, durationMs, fileSize, checksum, parsedName,
    parsedNumber, parsedTimestamp, lastModified, origin, matchStatus, matchConfidence, status, errorMessage,
    cloudStorageKey, createdAt,
)

fun TranscriptEntity.toDomain() = Transcript(id, callId, fullText, language, segments, speakerLabels, editedByUser, updatedAt)

fun InteractionEntity.toDomain() = Interaction(id, customerId, callId, type, description, interactionDate, source)

fun CustomerMemoryEntity.toDomain() = MemoryFact(id, customerId, fact, category, valueKey, sourceCallId, confidence, validity, conflictsWithId, createdAt)

fun ActionEntity.toDomain() = SalesAction(
    id, customerId, callId, title, description, reason, priority, actionType, sourceType, dueDate, dueTime,
    datePhrase, dateAmbiguous, suggestedTime, expectedOutcome, confidence, status, requiresApproval, dedupeKey,
    evidenceSegmentIds, snoozedUntil, completedAt, createdAt, updatedAt,
)

fun ReminderEntity.toDomain() = Reminder(id, actionId, calendarEventId, reminderTime, localDateTime, zoneId, allDay, status, createdAt)

fun DraftEntity.toDomain() = Draft(id, callId, customerId, kind, subject, body)

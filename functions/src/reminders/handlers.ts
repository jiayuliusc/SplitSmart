import {Firestore, Timestamp, DocumentData} from "firebase-admin/firestore";
import {PaymentReminder, MAX_ABSOLUTE_CENTS} from "../contracts/v1";
import {Actor} from "../identity/handlers";
import {requireThat} from "../infrastructure/errors";
import * as validate from "../infrastructure/validation";
import {mutate} from "../infrastructure/receipts";
import {readyProfile, time} from "../infrastructure/records";
import {readFinancialLedger, balances} from "../financial/ledger";

export type ReminderCall = "sendPaymentReminder" | "getReceivedReminders" | "setReminderReadState";

function record(reminderId: string, data: DocumentData): PaymentReminder {
  requireThat(data.schemaVersion === 1 && data.currency === "USD" && typeof data.isRead === "boolean" &&
    Number.isSafeInteger(data.amountCents) && data.amountCents > 0 && BigInt(data.amountCents) <= MAX_ABSOLUTE_CENTS &&
    data.createdAt instanceof Timestamp && data.updatedAt instanceof Timestamp,
  "INTERNAL", "Invalid stored reminder.");
  return {reminderId, senderId: data.senderId, recipientId: data.recipientId, groupId: data.groupId,
    senderName: data.senderName, groupName: data.groupName, amountCents: String(data.amountCents) as `${bigint}`,
    currency: "USD", isRead: data.isRead, createdAt: time(data.createdAt), updatedAt: time(data.updatedAt)};
}

export async function handleReminderCall(db: Firestore, actor: Actor, operation: ReminderCall, raw: unknown): Promise<unknown> {
  validate.id(actor.uid, "uid");
  if (operation === "getReceivedReminders") {
    validate.envelope(raw, [], false);
    return db.runTransaction(async tx => {
      await readyProfile(db, tx, actor.uid);
      // A recipient-only equality query needs no new composite index. Course-project inboxes are small.
      const snapshot = await tx.get(db.collection("reminders").where("recipientId", "==", actor.uid));
      const reminders = snapshot.docs.map(doc => record(doc.id, doc.data()));
      reminders.sort((a, b) => b.createdAt.seconds - a.createdAt.seconds ||
        b.createdAt.nanoseconds - a.createdAt.nanoseconds || (a.reminderId < b.reminderId ? 1 : -1));
      return {schemaVersion: 1, reminders};
    });
  }
  if (operation === "sendPaymentReminder") {
    const data = validate.envelope(raw, ["groupId", "recipientId", "expectedRevision"]);
    const groupId = validate.id(data.groupId);
    const recipientId = validate.id(data.recipientId, "recipientId");
    const revision = validate.revision(data.expectedRevision);
    const ref = db.collection("reminders").doc();
    return mutate(db, actor.uid, operation, data, async tx => {
      const {group, ledger} = await readFinancialLedger(db, tx, actor.uid, groupId, revision);
      requireThat(recipientId !== actor.uid && ledger.memberIds.includes(recipientId),
        "VALIDATION", "Choose another member of this group.", "recipientId");
      const amount = balances(ledger).get(actor.uid)!.get(recipientId)!;
      requireThat(amount > 0n, "VALIDATION", "This member does not owe you money in this group.", "recipientId");
      const sender = await readyProfile(db, tx, actor.uid);
      const now = Timestamp.now();
      const stored = {schemaVersion: 1, senderId: actor.uid, recipientId, groupId,
        senderName: sender.get("name"), groupName: group.get("name"), amountCents: Number(amount),
        currency: "USD", isRead: false, createdAt: now, updatedAt: now};
      return {response: {schemaVersion: 1, requestId: data.requestId, value: record(ref.id, stored)},
        write: transaction => { transaction.create(ref, stored); }};
    });
  }
  const data = validate.envelope(raw, ["reminderId", "isRead"]);
  const reminderId = validate.id(data.reminderId, "reminderId");
  requireThat(typeof data.isRead === "boolean", "VALIDATION", "Choose read or unread.", "isRead");
  return mutate(db, actor.uid, operation, data, async tx => {
    await readyProfile(db, tx, actor.uid);
    const ref = db.doc(`reminders/${reminderId}`);
    const existing = await tx.get(ref);
    requireThat(existing.exists, "NOT_FOUND", "This reminder no longer exists.");
    requireThat(existing.get("recipientId") === actor.uid, "PERMISSION_DENIED", "This reminder is private to its recipient.");
    const updatedAt = Timestamp.now();
    const updated = {...existing.data()!, isRead: data.isRead, updatedAt};
    return {response: {schemaVersion: 1, requestId: data.requestId, value: record(reminderId, updated)},
      write: transaction => { transaction.update(ref, {isRead: data.isRead, updatedAt}); }};
  });
}

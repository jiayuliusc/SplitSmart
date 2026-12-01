import {createHash} from "node:crypto";
import {DocumentReference, FieldPath, Firestore, Timestamp, Transaction} from "firebase-admin/firestore";
import {checkedShares, planExpense} from "../expenses/create-plan";
import {balances, readFinancialLedger} from "../financial/ledger";
import {requireThat} from "../infrastructure/errors";
import {mutate} from "../infrastructure/receipts";
import {authorizedGroup} from "../infrastructure/records";
import * as validate from "../infrastructure/validation";
import {Bill, billWire, Occurrence, occurrenceWire, readBill, readOccurrence} from "./records";
import {countThrough, zonedDate} from "./schedule";

import {recurringFields, RecurringBillDetail, RecurringBillList, RecurringCall} from "./contracts";
export type {RecurringCall} from "./contracts";

type Write = (tx: Transaction) => void;

async function page(tx: Transaction, ref: FirebaseFirestore.CollectionReference, cursor: string, descending = false) {
  let query = descending ? ref.orderBy("scheduledDate", "desc") : ref.orderBy(FieldPath.documentId());
  if (cursor) query = query.startAfter(cursor);
  const snapshot = await tx.get(query.limit(51));
  return {docs: snapshot.docs.slice(0, 50), nextCursor: snapshot.size > 50 ? snapshot.docs[49].id : ""};
}

/** Consume one eligible index. No scan over calendar years or past pauses is required. */
async function advance(tx: Transaction, ref: DocumentReference, bill: Bill, writes: Write[]) {
  if (!bill.closedCount) { bill.activeIndex++; return; }
  const segments = await tx.get(ref.collection("segments").orderBy("start").limit(2));
  const first = segments.docs[0];
  requireThat(first && first.get("start") === bill.oldestClosedIndex, "INTERNAL", "Invalid recurring backlog.");
  const next = first.get("start") + 1;
  if (next < first.get("end")) {
    writes.push(t => t.update(first.ref, {start: next}));
    bill.oldestClosedIndex = next;
  } else {
    writes.push(t => t.delete(first.ref));
    bill.oldestClosedIndex = segments.docs[1]?.get("start") ?? null;
  }
  bill.closedCount--;
}

export async function handleRecurringCall(db: Firestore, actor: {uid: string}, op: RecurringCall, raw: unknown, instant = new Date()): Promise<unknown> {
  validate.id(actor.uid, "uid");
  const read = op === "getRecurringBills" || op === "getRecurringBillDetail";
  const data = validate.envelope(raw, ["groupId", ...recurringFields[op], ...(read ? [] : ["expectedRevision"])], !read);
  const groupId = validate.id(data.groupId);
  const bills = db.collection("groups/" + groupId + "/recurringBills");
  if (read) {
    const cursor = data.cursor === "" ? "" : op === "getRecurringBills" ? validate.id(data.cursor, "cursor") : validate.localDate(data.cursor);
    return db.runTransaction(async tx => {
      const group = await authorizedGroup(db, tx, actor.uid, groupId, false);
      const header = {schemaVersion: 1 as const, revision: String(group.get("revision"))};
      if (op === "getRecurringBills") {
        const result = await page(tx, bills, cursor);
        return {...header, bills: result.docs.map(doc => billWire(doc.id, groupId, readBill(doc), instant)), nextCursor: result.nextCursor} satisfies RecurringBillList;
      }
      const ref = bills.doc(validate.id(data.billId, "billId"));
      const bill = readBill(await tx.get(ref));
      const history = await page(tx, ref.collection("occurrences"), cursor, true);
      const occurrences = await Promise.all(history.docs.map(async doc => {
        const record = readOccurrence(doc);
        const deleted = record.expenseId ? !(await tx.get(group.ref.collection("expenses").doc(record.expenseId))).exists : false;
        return occurrenceWire(record, bill.state === "ENDED", deleted);
      }));
      return {...header, bill: billWire(ref.id, groupId, bill, instant), occurrences, nextCursor: history.nextCursor} satisfies RecurringBillDetail;
    }, {readOnly: true});
  }
  const expected = validate.revision(data.expectedRevision);
  const ref = op === "createRecurringBill" ? bills.doc() : bills.doc(validate.id(data.billId, "billId"));
  const now = Timestamp.fromDate(instant);
  return mutate(db, actor.uid, op, data, async tx => {
    const financial = op === "postRecurringOccurrence" ? await readFinancialLedger(db, tx, actor.uid, groupId, expected) : undefined;
    const group = financial?.group ?? await authorizedGroup(db, tx, actor.uid, groupId, false, expected);
    const members: string[] = group.get("memberIds");
    const writes: Write[] = [];
    let bill: Bill;
    let value: unknown;
    if (op === "createRecurringBill") {
      const draft = validate.expenseDraft(data.draft);
      checkedShares(draft, members);
      const zone = validate.string(data.timeZone, "timeZone", 128);
      const anchor = validate.localDate(data.firstDueDate);
      requireThat(anchor >= zonedDate(instant, zone), "VALIDATION", "Choose today or a future date.", "firstDueDate");
      requireThat(data.frequency === "MONTHLY" || data.frequency === "WEEKLY", "VALIDATION", "Invalid frequency.", "frequency");
      bill = {schemaVersion: 1, currency: "USD", creatorId: actor.uid, defaultDraft: draft, anchorDate: anchor, timeZone: zone,
        frequency: data.frequency, state: "ACTIVE", templateVersion: 1, activeIndex: 0, closedCount: 0,
        oldestClosedIndex: null, createdAt: now, updatedAt: now};
      writes.push(t => t.create(ref, bill));
    } else {
      bill = readBill(await tx.get(ref));
      requireThat(bill.creatorId === actor.uid, "PERMISSION_DENIED", "Only the creator can change this recurring bill.");
      requireThat(bill.templateVersion === validate.revision(data.expectedTemplateVersion), "CONFLICT", "The bill changed. Refresh before continuing.");
      requireThat(bill.state !== "ENDED", "CONFLICT", "This recurring bill has ended.");
      const before = billWire(ref.id, groupId, bill, instant);
      if (op === "updateRecurringBill") {
        bill.defaultDraft = validate.expenseDraft(data.defaultDraft);
        checkedShares(bill.defaultDraft, members);
      } else if (op === "setRecurringBillState") {
        const end = countThrough(bill.anchorDate, bill.frequency, before.today);
        if (data.action === "PAUSE") {
          requireThat(bill.state === "ACTIVE", "CONFLICT", "This schedule is already paused.");
          const start = bill.activeIndex;
          if (end > start) {
            const segment = ref.collection("segments").doc(String(start));
            writes.push(t => t.create(segment, {schemaVersion: 1, start, end}));
            bill.oldestClosedIndex ??= start;
            bill.closedCount += end - start;
          }
          bill.state = "PAUSED";
          bill.pausedAt = now;
        } else if (data.action === "RESUME") {
          requireThat(bill.state === "PAUSED", "CONFLICT", "This schedule is already active.");
          bill.activeIndex = Math.max(bill.activeIndex, end);
          bill.state = "ACTIVE";
          delete bill.pausedAt;
        } else {
          requireThat(data.action === "END", "VALIDATION", "Unknown schedule action.", "action");
          bill.state = "ENDED";
          bill.endedAt = now;
        }
      } else {
        const date = validate.localDate(data.scheduledDate);
        requireThat(date === before.nextDueDate && date <= before.today, "CONFLICT", "Only the oldest due occurrence can be reviewed.");
        const child = ref.collection("occurrences").doc(date);
        const prior = await tx.get(child);
        const occurrence: Occurrence = prior.exists ? readOccurrence(prior) : {schemaVersion: 1, scheduledDate: date,
          defaultDraft: bill.defaultDraft, templateVersion: bill.templateVersion, state: "PENDING", createdAt: now};
        requireThat(occurrence.schemaVersion === 1 && occurrence.state === "PENDING", "CONFLICT", "This occurrence was already resolved.");
        if (op === "prepareRecurringOccurrence") {
          checkedShares(occurrence.defaultDraft, members);
          if (prior.exists) return {response: {schemaVersion: 1, requestId: data.requestId, groupRevision: String(expected), value: occurrenceWire(occurrence, false)}, write: () => {}};
        } else {
          if (op === "postRecurringOccurrence") {
            requireThat(prior.exists && financial, "CONFLICT", "Open this occurrence for review before posting.");
            const input = validate.expenseDraft(data.reviewedDraft);
            const hash = createHash("sha256").update(JSON.stringify([groupId, ref.id, date])).digest("hex");
            const expense = group.ref.collection("expenses").doc("recurring_" + hash);
            const plan = planExpense(expense.id, groupId, input, members, {schemaVersion: 1, currency: "USD", creatorId: actor.uid,
              localDate: date, createdAt: now, updatedAt: now});
            balances({...financial.ledger, expenses: [...financial.ledger.expenses, plan.value]});
            writes.push(t => t.create(expense, plan.stored));
            occurrence.expenseId = expense.id;
            occurrence.state = "POSTED";
            value = plan.value;
          } else {
            occurrence.state = "SKIPPED";
          }
          occurrence.resolverId = actor.uid;
          occurrence.resolvedAt = now;
          await advance(tx, ref, bill, writes);
        }
        writes.push(t => t.set(child, occurrence));
        value ??= occurrenceWire(occurrence, false);
      }
      requireThat(bill.templateVersion < Number.MAX_SAFE_INTEGER, "OUT_OF_RANGE", "Template version is exhausted.");
      bill.templateVersion++;
      bill.updatedAt = now;
      writes.push(t => t.set(ref, bill));
    }
    const revision = expected + 1;
    return {response: {schemaVersion: 1, requestId: data.requestId, groupRevision: String(revision),
      value: value ?? billWire(ref.id, groupId, bill, instant)}, write: transaction => {
      for (const write of writes) write(transaction);
      transaction.update(group.ref, {revision, updatedAt: now});
    }};
  });
}

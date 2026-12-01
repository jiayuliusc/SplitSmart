import {DocumentSnapshot, Timestamp} from "firebase-admin/firestore";
import {checkedShares, Draft} from "../expenses/create-plan";
import {time} from "../infrastructure/records";
import * as validate from "../infrastructure/validation";
import {DomainError, requireThat} from "../infrastructure/errors";
import {countThrough, dateAt, Frequency, zonedDate} from "./schedule";

export interface Bill {
  schemaVersion: 1;
  currency: "USD";
  creatorId: string;
  defaultDraft: Draft;
  anchorDate: string;
  frequency: Frequency;
  timeZone: string;
  state: "ACTIVE" | "PAUSED" | "ENDED";
  templateVersion: number;
  // Closed segments contain only outstanding pre-pause dates. The active segment starts at activeIndex.
  activeIndex: number;
  closedCount: number;
  oldestClosedIndex: number | null;
  createdAt: Timestamp;
  updatedAt: Timestamp;
  pausedAt?: Timestamp;
  endedAt?: Timestamp;
}

export interface Occurrence {
  schemaVersion: 1;
  scheduledDate: string;
  defaultDraft: Draft;
  state: "PENDING" | "POSTED" | "SKIPPED";
  templateVersion: number;
  expenseId?: string;
  createdAt: Timestamp;
  resolverId?: string;
  resolvedAt?: Timestamp;
}

function stored<T>(decode: () => T): T {
  try { return decode(); } catch {
    throw new DomainError("INTERNAL", "Invalid stored recurring bill record.");
  }
}

const index = (value: unknown): value is number => typeof value === "number" && Number.isSafeInteger(value) && value >= 0;

export function readBill(snap: DocumentSnapshot): Bill {
  requireThat(snap.exists, "NOT_FOUND", "This recurring bill no longer exists.");
  return stored(() => {
    const data = snap.data()!;
    requireThat(data.schemaVersion === 1 && data.currency === "USD" &&
      (data.frequency === "WEEKLY" || data.frequency === "MONTHLY") &&
      ["ACTIVE", "PAUSED", "ENDED"].includes(data.state) &&
      index(data.templateVersion) && data.templateVersion >= 1 && index(data.activeIndex) && index(data.closedCount) &&
      (data.closedCount === 0 ? data.oldestClosedIndex === null : index(data.oldestClosedIndex)) &&
      data.createdAt instanceof Timestamp && data.updatedAt instanceof Timestamp, "INTERNAL", "Invalid template.");
    validate.id(data.creatorId);
    validate.localDate(data.anchorDate);
    zonedDate(data.createdAt.toDate(), data.timeZone);
    const draft = validate.expenseDraft(data.defaultDraft);
    checkedShares(draft, draft.participantIds);
    return data as Bill;
  });
}

export function readOccurrence(snap: DocumentSnapshot): Occurrence {
  return stored(() => {
    const data = snap.data()!;
    requireThat(data.schemaVersion === 1 && data.scheduledDate === snap.id && index(data.templateVersion) &&
      data.templateVersion >= 1 && ["PENDING", "POSTED", "SKIPPED"].includes(data.state) &&
      data.createdAt instanceof Timestamp, "INTERNAL", "Invalid occurrence.");
    validate.localDate(data.scheduledDate);
    if (data.state === "POSTED") validate.id(data.expenseId);
    if (data.state !== "PENDING") {
      validate.id(data.resolverId);
      requireThat(data.resolvedAt instanceof Timestamp, "INTERNAL", "Invalid resolution.");
    }
    const draft = validate.expenseDraft(data.defaultDraft);
    checkedShares(draft, draft.participantIds);
    return data as Occurrence;
  });
}

export function billWire(billId: string, groupId: string, bill: Bill, instant: Date) {
  const {creatorId, defaultDraft, anchorDate, frequency, timeZone, state} = bill;
  const today = zonedDate(instant, timeZone);
  const active = state === "ACTIVE";
  const index = bill.oldestClosedIndex ?? (active ? bill.activeIndex : null);
  const nextDueDate = index === null || state === "ENDED" ? undefined : dateAt(anchorDate, frequency, index);
  const activeDue = active ? Math.max(0, countThrough(anchorDate, frequency, today) - bill.activeIndex) : 0;
  return {billId, groupId, creatorId, defaultDraft, anchorDate, frequency, timeZone, state, today,
    templateVersion: String(bill.templateVersion), ...(nextDueDate ? {nextDueDate} : {}),
    dueCount: state === "ENDED" ? 0 : Math.min(1000, activeDue + bill.closedCount),
    createdAt: time(bill.createdAt), updatedAt: time(bill.updatedAt)};
}

export function occurrenceWire(record: Occurrence, ended: boolean, deleted = false) {
  return {scheduledDate: record.scheduledDate, defaultDraft: record.defaultDraft, templateVersion: String(record.templateVersion),
    state: ended && record.state === "PENDING" ? "SKIPPED" : record.state,
    ...(record.expenseId ? {expenseId: record.expenseId, expenseDeleted: deleted} : {})};
}

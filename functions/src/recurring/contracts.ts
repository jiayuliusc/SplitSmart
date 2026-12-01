import type {billWire, occurrenceWire} from "./records";

export type RecurringBill = ReturnType<typeof billWire>;
export type RecurringOccurrence = ReturnType<typeof occurrenceWire>;
export interface RecurringPage {
  schemaVersion: 1;
  revision: string;
  nextCursor: string;
}
export interface RecurringBillList extends RecurringPage { bills: RecurringBill[] }
export interface RecurringBillDetail extends RecurringPage { bill: RecurringBill; occurrences: RecurringOccurrence[] }

export const recurringFields = {
  getRecurringBills: ["cursor"],
  getRecurringBillDetail: ["billId", "cursor"],
  createRecurringBill: ["draft", "firstDueDate", "frequency", "timeZone"],
  updateRecurringBill: ["billId", "expectedTemplateVersion", "defaultDraft"],
  setRecurringBillState: ["billId", "expectedTemplateVersion", "action"],
  prepareRecurringOccurrence: ["billId", "expectedTemplateVersion", "scheduledDate"],
  skipRecurringOccurrence: ["billId", "expectedTemplateVersion", "scheduledDate"],
  postRecurringOccurrence: ["billId", "expectedTemplateVersion", "scheduledDate", "reviewedDraft"],
};
export type RecurringCall = keyof typeof recurringFields;

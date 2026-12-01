import {DocumentData} from "firebase-admin/firestore";
import {expenseRecord} from "../financial/ledger";
import {requireThat} from "../infrastructure/errors";
import {expenseDraft} from "../infrastructure/validation";
import {computeShares} from "./shares";

export type Draft = ReturnType<typeof expenseDraft>;

export function checkedShares(input: Draft, memberIds: readonly string[]) {
  requireThat(input.participantIds.every(uid => memberIds.includes(uid)), "VALIDATION", "All participants must be group members.", "participantIds");
  requireThat(memberIds.includes(input.payerId), "VALIDATION", "Payer must be a group member.", "payerId");
  return computeShares(input.amountCents, input.participantIds, input.splitMethod, input.splitInputs);
}

/** Build the same stored and wire records for reviewed and manually entered expenses. */
export function planExpense(id: string, groupId: string, input: Draft, memberIds: readonly string[], metadata: DocumentData) {
  const shares = checkedShares(input, memberIds);
  const {splitInputs: _inputs, ...fields} = input;
  const stored = {...metadata, ...fields, amountCents: Number(input.amountCents),
    shares: shares.map(share => ({...share, amountCents: Number(share.amountCents)}))};
  return {stored, value: expenseRecord(id, groupId, stored)};
}

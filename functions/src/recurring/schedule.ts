import {requireThat} from "../infrastructure/errors";

export type Frequency = "WEEKLY" | "MONTHLY";

export function zonedDate(instant: Date, zone: unknown): string {
  requireThat(typeof zone === "string" && zone.length > 0 && zone.length <= 128 && !/^[+-]/.test(zone),
    "VALIDATION", "Choose a valid time zone.", "timeZone");
  let parts;
  try {
    parts = new Intl.DateTimeFormat("en-US", {timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit"}).formatToParts(instant);
  } catch {
    requireThat(false, "VALIDATION", "Choose a valid time zone.", "timeZone");
  }
  const part = (key: string) => parts.find(value => value.type === key)!.value;
  return part("year").padStart(4, "0") + "-" + part("month") + "-" + part("day");
}

const midnight = (date: string) => new Date(date + "T00:00:00.000Z");
export function dateAt(anchor: string, frequency: Frequency, index: number): string | undefined {
  const date = midnight(anchor);
  if (frequency === "WEEKLY") date.setUTCDate(date.getUTCDate() + index * 7);
  else {
    const day = date.getUTCDate();
    date.setUTCMonth(date.getUTCMonth() + index + 1, 0);
    date.setUTCDate(Math.min(day, date.getUTCDate()));
  }
  return date.getUTCFullYear() <= 9999 ? date.toISOString().slice(0,10) : undefined;
}

/** Number of anchored dates at or before cutoff, including the anchor. */
export function countThrough(anchor: string, frequency: Frequency, cutoff: string): number {
  if (cutoff < anchor) return 0;
  const start = midnight(anchor), end = midnight(cutoff);
  if (frequency === "WEEKLY") return 1 + Math.floor((end.getTime() - start.getTime()) / (7 * 86400000));
  const months = (end.getUTCFullYear() - start.getUTCFullYear()) * 12 + end.getUTCMonth() - start.getUTCMonth();
  return months + (dateAt(anchor, frequency, months)! <= cutoff ? 1 : 0);
}

/**
 * A quick look at a register CSV before it is uploaded: the header, the first rows and any missing columns.
 * Only a preview. The server checks the whole file and decides what is imported.
 */
export type CsvPreview = {
  header: string[];
  rows: string[][];
  /** Data rows in the file (non-empty lines after the header). */
  rowCount: number;
  missing: string[];
};

const REQUIRED = ["name", "refId", "indexNumber"] as const;

/** Splits CSV text into records (RFC 4180 quotes, CRLF or LF). Empty lines are skipped. */
export function parseCsv(text: string): string[][] {
  const records: string[][] = [];
  let record: string[] = [];
  let field = "";
  let quoted = false;
  const source = text.startsWith("﻿") ? text.slice(1) : text;
  for (let i = 0; i < source.length; i++) {
    const char = source[i];
    if (quoted) {
      if (char === '"' && source[i + 1] === '"') {
        field += '"';
        i++;
      } else if (char === '"') {
        quoted = false;
      } else {
        field += char;
      }
    } else if (char === '"') {
      quoted = true;
    } else if (char === ",") {
      record.push(field);
      field = "";
    } else if (char === "\n" || char === "\r") {
      if (char === "\r" && source[i + 1] === "\n") i++;
      record.push(field);
      if (record.some((value) => value.trim() !== "")) records.push(record);
      record = [];
      field = "";
    } else {
      field += char;
    }
  }
  record.push(field);
  if (record.some((value) => value.trim() !== "")) records.push(record);
  return records;
}

export function previewCsv(text: string, maxRows = 5): CsvPreview {
  const [header = [], ...rows] = parseCsv(text);
  const names = header.map((name) => name.trim());
  const lower = names.map((name) => name.toLowerCase());
  const missing = REQUIRED.filter((column) => !lower.includes(column.toLowerCase()));
  return {
    header: names,
    rows: rows.slice(0, maxRows).map((row) => row.map((v) => v.trim())),
    rowCount: rows.length,
    missing,
  };
}

/** A sample file a lecturer can download and fill in. */
export const SAMPLE_REGISTER_CSV = "name,refId,indexNumber\r\nAma Mensah,20512345,9412520\r\n";

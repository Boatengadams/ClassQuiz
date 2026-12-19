import { useState } from "react";
import {
  MAX_IMPORT_BYTES,
  courseErrorMessage,
  importReasonText,
  importRegister,
} from "../api/courses";
import { SAMPLE_REGISTER_CSV, previewCsv, type CsvPreview } from "../api/registerCsv";
import type { ImportReport } from "../api/types";
import { Button } from "../components/Foundation";
import Modal from "../components/Modal";
import { clickAttr } from "../observability/analytics";

type Step =
  | { step: "choose"; error?: string }
  | { step: "preview"; file: File; preview: CsvPreview; error?: string; uploading?: boolean }
  | { step: "report"; report: ImportReport };

/** Choose a CSV, see its first rows, import it and read the server's row-by-row report. */
export default function RegisterImportDialog({
  courseId,
  onClose,
  upload: uploadFile,
  title = "Import a register",
  reasonText = importReasonText,
}: {
  courseId: string;
  /** Called with the number of students imported (0 when nothing was). */
  onClose: (imported: number) => void;
  /** Where the file goes; a course's register unless given (a class uses its own, F30). */
  upload?: (file: File) => Promise<ImportReport>;
  title?: string;
  /** Why a row was skipped, in words. */
  reasonText?: (reason: ImportReport["rows"][number]["reason"]) => string;
}) {
  const [state, setState] = useState<Step>({ step: "choose" });
  const imported = state.step === "report" ? state.report.imported : 0;
  const close = () => onClose(imported);

  async function choose(file: File | undefined) {
    if (!file) return;
    if (file.size > MAX_IMPORT_BYTES) {
      setState({
        step: "choose",
        error: "The file is larger than 2 MB. Split the register into smaller files.",
      });
      return;
    }
    try {
      setState({ step: "preview", file, preview: previewCsv(await file.text()) });
    } catch {
      setState({
        step: "choose",
        error: "The file couldn't be read. Save it as CSV (UTF-8) and try again.",
      });
    }
  }

  async function upload() {
    if (state.step !== "preview") return;
    setState({ ...state, uploading: true, error: undefined });
    try {
      const send = uploadFile ?? ((file: File) => importRegister(courseId, file));
      setState({ step: "report", report: await send(state.file) });
    } catch (error) {
      setState({ ...state, uploading: false, error: courseErrorMessage(error) });
    }
  }

  const sampleHref = `data:text/csv;charset=utf-8,${encodeURIComponent(SAMPLE_REGISTER_CSV)}`;

  return (
    <Modal
      open
      onClose={close}
      title={state.step === "report" ? "Import finished" : title}
      description={
        state.step === "report"
          ? undefined
          : "A UTF-8 CSV with the columns name, refId and indexNumber, up to 2 MB and 5,000 students."
      }
    >
      <div className="register-import">
        {state.step === "choose" && (
          <>
            <label className="file-drop">
              <input
                type="file"
                accept=".csv,text/csv"
                onChange={(event) => void choose(event.currentTarget.files?.[0])}
              />
              <span className="file-drop-title">Choose a CSV file</span>
              <span className="file-drop-hint">Nothing is imported until you confirm.</span>
            </label>
            <a className="import-sample" href={sampleHref} download="register-sample.csv">
              Download a sample file
            </a>
            {state.error && (
              <p className="form-error" role="alert">
                {state.error}
              </p>
            )}
            <div className="dialog-actions">
              <Button variant="secondary" onClick={close}>
                Cancel
              </Button>
            </div>
          </>
        )}

        {state.step === "preview" && (
          <>
            <p className="import-file">
              <strong>{state.file.name}</strong> ·{" "}
              <span className="numeric">{state.preview.rowCount}</span> rows
            </p>
            {state.preview.missing.length > 0 && (
              <p className="form-error" role="alert">
                The first row must name the columns name, refId and indexNumber. Missing:{" "}
                {state.preview.missing.join(", ")}.
              </p>
            )}
            {state.preview.header.length > 0 && (
              <div className="import-preview" tabIndex={0} aria-label="First rows of the file">
                <table>
                  <thead>
                    <tr>
                      {state.preview.header.map((name, i) => (
                        <th key={i} scope="col">
                          {name}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {state.preview.rows.map((row, r) => (
                      <tr key={r}>
                        {state.preview.header.map((_, c) => (
                          <td key={c}>{row[c] ?? ""}</td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            <p className="field-hint">
              Every row is checked again on the server. Rows with problems are skipped and listed.
            </p>
            {state.error && (
              <p className="form-error" role="alert">
                {state.error}
              </p>
            )}
            <div className="dialog-actions">
              <Button variant="secondary" onClick={() => setState({ step: "choose" })}>
                Choose another file
              </Button>
              <Button
                loading={state.uploading}
                disabled={state.preview.missing.length > 0 || state.preview.rowCount === 0}
                onClick={() => void upload()}
                {...clickAttr("register.import")}
              >
                Import {state.preview.rowCount} {state.preview.rowCount === 1 ? "row" : "rows"}
              </Button>
            </div>
          </>
        )}

        {state.step === "report" && (
          <Report report={state.report} onDone={close} reasonText={reasonText} />
        )}
      </div>
    </Modal>
  );
}

function Report({
  report,
  onDone,
  reasonText,
}: {
  report: ImportReport;
  onDone: () => void;
  reasonText: (reason: ImportReport["rows"][number]["reason"]) => string;
}) {
  const skipped = report.rows.filter((row) => row.status === "skipped");
  return (
    <>
      <div className="import-summary" role="status">
        <p>
          <strong className="numeric">{report.imported}</strong> imported
        </p>
        <p className={report.skipped ? "is-warning" : ""}>
          <strong className="numeric">{report.skipped}</strong> skipped
        </p>
      </div>
      {skipped.length > 0 && (
        <div className="import-preview" tabIndex={0} aria-label="Skipped rows">
          <table>
            <thead>
              <tr>
                <th scope="col">Line</th>
                <th scope="col">Index number</th>
                <th scope="col">Why it was skipped</th>
              </tr>
            </thead>
            <tbody>
              {skipped.map((row) => (
                <tr key={row.row}>
                  <td className="numeric">{row.row}</td>
                  <td className="numeric">{row.indexNumber ?? "—"}</td>
                  <td className="import-reason">{reasonText(row.reason)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {skipped.length > 0 && (
        <p className="field-hint">
          Fix these lines in your file and import it again. Rows already imported are skipped as
          duplicates.
        </p>
      )}
      <div className="dialog-actions">
        <Button onClick={onDone}>Done</Button>
      </div>
    </>
  );
}

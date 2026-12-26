import { useEffect, useState } from "react";
import { Button } from "../../components/Foundation";
import Modal from "../../components/Modal";
import { SkeletonList } from "../../components/Skeleton";
import { showToast } from "../../components/toast";
import { listSettings, settingErrorMessage, updateSetting } from "../../api/adminOps";
import type { AppSetting } from "../../api/types";

/**
 * F90 (B63): limits the admin changes without a deploy. Each change asks for a reason and shows old → new before it
 * is saved; it applies within 30 seconds and is in the activity log.
 */
export default function AdminSettings() {
  const [settings, setSettings] = useState<AppSetting[] | null>(null);
  const [editing, setEditing] = useState<AppSetting | null>(null);
  const [value, setValue] = useState("");
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState("");

  const load = () =>
    listSettings()
      .then(setSettings)
      .catch((error) => setProblem(settingErrorMessage(error)));

  useEffect(() => {
    void load();
  }, []);

  const open = (s: AppSetting) => {
    setEditing(s);
    setValue(String(s.value));
    setReason("");
    setProblem("");
  };

  async function save() {
    if (!editing) return;
    setBusy(true);
    setProblem("");
    try {
      const saved = await updateSetting(editing.name, Number(value), reason);
      setSettings((list) => list?.map((s) => (s.name === saved.name ? saved : s)) ?? null);
      showToast("Setting saved", { description: `${saved.label}: ${saved.value} ${saved.unit}` });
      setEditing(null);
    } catch (error) {
      setProblem(settingErrorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  const number = Number(value);
  const valid =
    editing !== null && Number.isInteger(number) && number >= editing.min && number <= editing.max;

  return (
    <div className="admin-page">
      <header className="admin-page__head">
        <div>
          <h1>Settings</h1>
          <p>
            Limits for check-in, lectures, quizzes and AI. A change applies within 30 seconds and is
            logged.
          </p>
        </div>
      </header>
      {settings === null ? (
        <SkeletonList rows={6} label="Loading settings" />
      ) : (
        <ul className="ops-settings">
          {settings.map((s) => (
            <li key={s.name} className="admin-card">
              <div>
                <strong>{s.label}</strong>
                <span>
                  {s.value} {s.unit}
                  {s.value !== s.defaultValue ? ` (default ${s.defaultValue})` : " (default)"} ·
                  allowed {s.min}–{s.max}
                  {s.updatedBy ? ` · changed by ${s.updatedBy}` : ""}
                </span>
              </div>
              <Button variant="secondary" size="sm" onClick={() => open(s)}>
                Change
              </Button>
            </li>
          ))}
        </ul>
      )}
      <Modal
        open={editing !== null}
        onClose={() => !busy && setEditing(null)}
        title={editing?.label ?? ""}
        description={
          editing ? `${editing.value} → ${valid ? number : "…"} ${editing.unit}` : undefined
        }
        actions={
          <>
            <Button variant="secondary" onClick={() => setEditing(null)} disabled={busy}>
              Cancel
            </Button>
            <Button
              loading={busy}
              disabled={busy || !valid || reason.trim().length < 3}
              onClick={() => void save()}
            >
              Save
            </Button>
          </>
        }
      >
        <label className="field">
          <span>
            New value ({editing?.min}–{editing?.max} {editing?.unit})
          </span>
          <input
            type="number"
            inputMode="numeric"
            value={value}
            onInput={(e) => setValue(e.currentTarget.value)}
          />
        </label>
        <label className="field">
          <span>Reason</span>
          <input value={reason} maxLength={300} onInput={(e) => setReason(e.currentTarget.value)} />
        </label>
        {problem && (
          <p className="field-error" role="alert">
            {problem}
          </p>
        )}
      </Modal>
    </div>
  );
}

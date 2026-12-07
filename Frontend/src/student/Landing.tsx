import { useState } from "react";
import { Button } from "../components/Foundation";
import Modal from "../components/Modal";
import { googleSignInUrl } from "../api/student";
import { GoogleButton, SignInLayout } from "./SignInParts";

/**
 * The front page for a signed-out visitor: the lecture-code box comes first. Tapping it (or typing, or Join) asks
 * the student to sign in, because check-in needs their linked account. Lecturers and admins have their own pages.
 */
export default function Landing({ offline }: { offline: boolean }) {
  const [asking, setAsking] = useState(false);
  const [leaving, setLeaving] = useState(false);
  const ask = () => setAsking(true);

  return (
    <SignInLayout
      offline={offline}
      action={
        <Button onClick={ask} disabled={offline}>
          Join
        </Button>
      }
    >
      <div className="code-only">
        <h1 className="visually-hidden">Join your lecture</h1>
        <label className="checkin-code landing-code">
          <span className="visually-hidden">Lecture code</span>
          <input
            readOnly
            value=""
            placeholder="K7MQ2X"
            aria-haspopup="dialog"
            onClick={ask}
            onKeyDown={(event) => {
              // typing a character, Enter or Space opens the sheet; Tab, Escape and arrows keep their jobs
              const typing = event.key.length === 1 && !event.ctrlKey && !event.metaKey && !event.altKey;
              if (typing || event.key === "Enter") {
                event.preventDefault();
                ask();
              }
            }}
          />
        </label>
      </div>

      <Modal
        open={asking}
        onClose={() => setAsking(false)}
        variant="sheet"
        title="Sign in to join"
        description="Check-in needs your student account. Continue with Google; the first time, you link it to your course register and add a passkey."
        actions={
          <>
            <GoogleButton
              loading={leaving}
              disabled={offline || leaving}
              onClick={() => {
                setLeaving(true);
                window.location.assign(googleSignInUrl());
              }}
            />
            <Button
              variant="ghost"
              onClick={() => window.location.assign("/student")}
              disabled={offline}
            >
              I already set up a passkey
            </Button>
          </>
        }
      />
    </SignInLayout>
  );
}

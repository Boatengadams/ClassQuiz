import { type ComponentChildren } from "preact";
import { useState } from "react";
import { type AppUser, getUserInitials } from "../auth";
import { Button } from "./Foundation";
import "../student-flow.css";

export default function UserProfileDialog({
  user,
  onUpdate,
  onClose,
  onSignOut,
  onChangePassword,
  children,
}: {
  user: AppUser;
  onUpdate: (user: AppUser) => void;
  onClose: () => void;
  onSignOut: () => void;
  onChangePassword?: () => void;
  /** Extra settings shown under the username (F60: the lecturer's Notifications switch). */
  children?: ComponentChildren;
}) {
  const [name, setName] = useState(user.name);
  const valid = name.trim().length >= 2 && name.trim().length <= 30;

  return (
    <div className="student-overlay" role="presentation" onMouseDown={onClose}>
      <div className="profile-dialog" role="dialog" aria-modal="true" aria-labelledby="profile-dialog-title" onMouseDown={(event) => event.stopPropagation()}>
        <div className="profile-dialog-heading"><span>{getUserInitials(user.name)}</span><div><h2 id="profile-dialog-title">Your profile</h2><p>{user.email}</p></div></div>
        <label><span>Username</span><input value={name} onChange={(event) => setName(event.currentTarget.value)} maxLength={30} /></label>
        <p className="profile-helper">This name appears on quiz rankings.</p>
        <div className="profile-dialog-actions"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button disabled={!valid} onClick={() => onUpdate({ ...user, name: name.trim() })}>Save username</Button></div>
        {children}
        <a href="/lecturer/quizzes">Create quiz</a>
        {onChangePassword && (
          <button className="profile-signout profile-change-password" onClick={onChangePassword}>
            Change password
          </button>
        )}
        <button className="profile-signout" onClick={onSignOut}>Sign out</button>
      </div>
    </div>
  );
}

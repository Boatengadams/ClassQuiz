import { useState } from "react";
import {
  AIBadge, BottomSheet, Button, Card, CountdownRing, DesktopSidebar, Dialog, EmptyState,
  ErrorBanner, ErrorState, Icon, InfoBanner, ListRow, LoadingSkeleton, MobileBottomBar,
  OfflineBanner, OptionButton, PinInput, ProgressBar, RankRow, Select, StatCard, StatusBadge,
  StepProgress, TabletSideRail, TextInput, Toast, Toggle,
} from "./components/Foundation";

const states = ["default", "pressed", "focus", "disabled", "loading"] as const;
const fieldStates = ["default", "focus", "filled", "error", "disabled"] as const;

function Section({ number, title, description, children }: { number: string; title: string; description?: string; children: React.ReactNode }) {
  return <section className="showcase-section" id={`section-${number}`}><header><span>{number}</span><div><h2>{title}</h2>{description && <p>{description}</p>}</div></header>{children}</section>;
}

function StateLabel({ children }: { children: React.ReactNode }) {
  return <div className="state-label">{children}</div>;
}

export default function App() {
  const [dialogOpen, setDialogOpen] = useState(false);
  const [sheetOpen, setSheetOpen] = useState(false);
  const [toastOpen, setToastOpen] = useState(false);

  return (
    <div className="app-shell">
      <header className="page-header">
        <div className="header-inner">
          <span className="eyebrow">QuickClass foundation</span>
          <h1>Design System</h1>
          <p>A light, accessible component foundation built for fast classroom interactions on any connection.</p>
          <div className="header-meta"><span>Phase 01</span><span>System UI</span><span>Mobile first</span></div>
        </div>
      </header>
      <main className="showcase">
        <Section number="01" title="Colors" description="A focused palette for clear hierarchy and accessible feedback.">
          <div className="color-grid">
            {[
              ["Primary", "#0EA5E9", "primary"], ["Primary dark", "#0369A1", "primary-dark"], ["Primary light", "#E0F2FE", "primary-light"],
              ["AI accent", "#0EA5E9", "ai"], ["AI light", "#E0F2FE", "ai-light"], ["Success", "#2B8A3E", "success"],
              ["Warning", "#E67700", "warning"], ["Error", "#C92A2A", "error"], ["Background", "#F5F7FA", "background"],
              ["Surface", "#FFFFFF", "surface"], ["Border", "#D9DEE5", "border"], ["Text", "#1F2933", "text"], ["Text muted", "#52606D", "muted"],
            ].map(([name, hex, token]) => <div className="color-swatch" key={name}><span className={`swatch swatch--${token}`} /><div><strong>{name}</strong><small>{hex}</small></div></div>)}
          </div>
        </Section>

        <Section number="02" title="Typography" description="System fonts keep every screen immediate and familiar.">
          <div className="type-list">
            <div><span>Rank number · 48/52 · Bold</span><p className="type-rank">01</p></div>
            <div><span>Display · 28/36 · Bold</span><p className="type-display">Ready to begin?</p></div>
            <div><span>Title · 22/28 · Semibold</span><p className="type-title">Quiz performance</p></div>
            <div><span>Question · 20/28 · Semibold</span><p className="type-question">Which organelle produces energy?</p></div>
            <div><span>Body · 16/24 · Regular</span><p>Students can answer from any modern smartphone.</p></div>
            <div><span>Label · 14/20 · Medium</span><p className="type-label">SESSION STATUS</p></div>
            <div><span>Caption · 12/16 · Regular</span><p className="type-caption">Updated a few seconds ago</p></div>
          </div>
        </Section>

        <Section number="03" title="Spacing, radius & elevation">
          <div className="foundation-grid">
            <Card><h3>Spacing scale</h3><div className="spacing-scale">{[4, 8, 12, 16, 24, 32, 48].map((size) => <div key={size}><span style={{ width: `${size}px` }} /><small>{size}</small></div>)}</div></Card>
            <Card><h3>Radius</h3><div className="radius-row"><span className="radius-8">8</span><span className="radius-12">12</span><span className="radius-16">16</span><span className="radius-full">Full</span></div></Card>
            <Card><h3>Elevation</h3><div className="elevation-examples"><span>Default</span><span>Overlay only</span></div></Card>
          </div>
        </Section>

        <Section number="04" title="Buttons" description="48 px touch targets across every variant and state.">
          {(["primary", "secondary", "ghost", "destructive"] as const).map((variant) => <div className="component-block" key={variant}><h3>{variant[0].toUpperCase() + variant.slice(1)}</h3><div className="state-grid">{states.map((state) => <div key={state}><StateLabel>{state}</StateLabel><Button variant={variant} visualState={state}>{state === "loading" ? "Saving" : "Continue"}</Button></div>)}</div></div>)}
        </Section>

        <Section number="05" title="Inputs" description="Labels and supporting messages remain visible in every context.">
          <div className="component-block"><h3>TextInput</h3><div className="field-grid">{fieldStates.map((state) => <div key={state}><StateLabel>{state}</StateLabel><TextInput label="Quiz title" state={state} /></div>)}</div></div>
          <div className="component-block"><h3>PinInput</h3><div className="field-grid pin-grid">{fieldStates.map((state) => <div key={state}><StateLabel>{state}</StateLabel><PinInput state={state} /></div>)}</div></div>
          <div className="component-block"><h3>Select</h3><div className="field-grid">{fieldStates.map((state) => <div key={state}><StateLabel>{state}</StateLabel><Select label="Subject" state={state} /></div>)}</div></div>
          <div className="component-block"><h3>Toggle</h3><div className="toggle-grid">{fieldStates.map((state) => <div key={state}><StateLabel>{state}</StateLabel><Toggle label="Show leaderboard" state={state} /></div>)}</div></div>
        </Section>

        <Section number="06" title="OptionButton">
          <div className="option-examples">{(["default", "selected", "correct", "incorrect", "disabled"] as const).map((state, index) => <div key={state}><StateLabel>{state}</StateLabel><OptionButton letter={(["A", "B", "C", "D", "A"] as const)[index]} state={state}>{["Mitochondria", "Nucleus", "Mitochondria", "Ribosome", "Cell wall"][index]}</OptionButton></div>)}</div>
        </Section>

        <Section number="07" title="CountdownRing" description="Status is communicated with text as well as color.">
          <div className="countdown-row"><div><StateLabel>normal</StateLabel><CountdownRing state="normal" /></div><div><StateLabel>low time</StateLabel><CountdownRing state="low" /></div><div><StateLabel>expired</StateLabel><CountdownRing state="expired" /></div></div>
        </Section>

        <Section number="08" title="Progress">
          <div className="progress-examples"><div><StateLabel>ProgressBar</StateLabel><ProgressBar value={68} label="Responses received" /></div><div><StateLabel>Step progress</StateLabel><StepProgress current={3} total={5} /></div></div>
        </Section>

        <Section number="09" title="Cards & rows">
          <div className="cards-grid"><Card><span className="eyebrow">Card</span><h3>Cell biology basics</h3><p>A neutral container for grouped content and actions.</p><Button variant="secondary">View details</Button></Card><StatCard label="Responses" value="487" detail="+24 in the last minute" /></div>
          <div className="rows-examples"><ListRow title="Cell structure quiz" description="12 questions · Updated today" /><ListRow title="Weekly results" description="486 participants" icon="chart" /><RankRow rank={1} name="Morgan Chen" score="4,920" time="2m 14s" /><RankRow rank={12} name="Alex Lee" score="3,840" time="2m 42s" own /></div>
        </Section>

        <Section number="10" title="Badges">
          <div className="badge-row"><StatusBadge status="Live" /><StatusBadge status="Draft" /><StatusBadge status="Complete" /><StatusBadge status="Offline" /><AIBadge /></div>
        </Section>

        <Section number="11" title="Banners & overlays" description="Actionable feedback without blocking the classroom flow.">
          <div className="banner-stack"><OfflineBanner /><InfoBanner /><ErrorBanner /></div>
          <div className="overlay-examples"><div><h3>Toast</h3><p>Short-lived confirmation.</p><Button variant="secondary" onClick={() => setToastOpen(true)}>Show toast</Button></div><div><h3>Dialog</h3><p>Focused desktop and tablet confirmation.</p><Button variant="secondary" onClick={() => setDialogOpen(true)}>Open dialog</Button></div><div><h3>BottomSheet</h3><p>Reachable mobile actions.</p><Button variant="secondary" onClick={() => setSheetOpen(true)}>Open sheet</Button></div></div>
        </Section>

        <Section number="12" title="State patterns">
          <div className="states-grid"><div><StateLabel>EmptyState</StateLabel><EmptyState /></div><div><StateLabel>LoadingSkeleton</StateLabel><LoadingSkeleton /></div><div><StateLabel>ErrorState</StateLabel><ErrorState /></div></div>
        </Section>

        <Section number="13" title="Navigation shells" description="Purpose-built shells at mobile, tablet, and desktop breakpoints.">
          <div className="nav-showcase"><div><StateLabel>Mobile · bottom bar</StateLabel><div className="phone-frame"><div className="placeholder-content"><span /><span /><span /></div><MobileBottomBar /></div></div><div><StateLabel>Tablet · side rail</StateLabel><div className="tablet-frame"><TabletSideRail /><div className="placeholder-content"><span /><span /><span /></div></div></div><div className="desktop-shell-example"><StateLabel>Desktop · sidebar</StateLabel><div className="desktop-frame"><DesktopSidebar /><div className="placeholder-content"><span /><span /><span /></div></div></div></div>
        </Section>

        <Section number="14" title="Icon set" description="Simple 24 px inline SVG icons with consistent 1.8 px strokes.">
          <div className="icon-grid">{(["home", "quiz", "chart", "user", "menu", "check", "close", "info", "warning", "wifiOff", "sparkles", "arrowRight", "inbox", "refresh"] as const).map((name) => <div key={name}><Icon name={name} /><small>{name}</small></div>)}</div>
        </Section>
      </main>
      <footer>QuickClass Design System · Phase 01</footer>
      {toastOpen && <Toast onClose={() => setToastOpen(false)} />}
      <Dialog open={dialogOpen} onClose={() => setDialogOpen(false)} />
      <BottomSheet open={sheetOpen} onClose={() => setSheetOpen(false)} />
    </div>
  );
}

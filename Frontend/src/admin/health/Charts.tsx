import { Fragment, type ReactNode } from "react";
import { barPercent, countText, countValue, heatLevel, WEEKDAYS } from "../../api/health";
import type { HealthCount, HealthHour } from "../../api/types";

/**
 * F62: plain HTML charts. One colour per chart (no legend needed); a hidden group ("fewer than 5") is drawn as a
 * short hatched bar and always says so in text. Every chart has a table view.
 */

export type BarRow = {
  key: string;
  label: string;
  /** A count (may be hidden) or a plain number. */
  value: HealthCount | number;
  /** What the bar shows, if not the value itself (e.g. "320 ms"). */
  text?: string;
  /** A second line under the label (e.g. a drop-off). */
  note?: ReactNode;
};

const valueOf = (v: HealthCount | number) => (typeof v === "number" ? v : countValue(v));
const hiddenOf = (v: HealthCount | number) => typeof v !== "number" && v.fewerThan5;
const textOf = (row: BarRow) =>
  row.text ?? (typeof row.value === "number" ? row.value.toLocaleString() : countText(row.value));

export function BarList({
  label,
  rows,
  valueHeading = "Value",
  empty = "Nothing in this range.",
}: {
  label: string;
  rows: BarRow[];
  valueHeading?: string;
  empty?: string;
}) {
  if (rows.length === 0) return <p className="admin-muted">{empty}</p>;
  const max = Math.max(0, ...rows.map((r) => valueOf(r.value)));
  return (
    <figure className="health-chart">
      <ul className="health-bars" aria-label={label}>
        {rows.map((row) => {
          const hidden = hiddenOf(row.value);
          return (
            <li key={row.key} className="health-bar" title={`${row.label}: ${textOf(row)}`}>
              <div className="health-bar__label">
                <span>{row.label}</span>
                <strong>{textOf(row)}</strong>
              </div>
              <div className="health-bar__track" aria-hidden="true">
                <span
                  className={hidden ? "health-bar__fill is-hidden" : "health-bar__fill"}
                  style={{ width: hidden ? "6%" : `${barPercent(valueOf(row.value), max)}%` }}
                />
              </div>
              {row.note && <small className="health-bar__note">{row.note}</small>}
            </li>
          );
        })}
      </ul>
      <TableView caption={label} head={["", valueHeading]}>
        {rows.map((row) => (
          <tr key={row.key}>
            <th scope="row">{row.label}</th>
            <td>{textOf(row)}</td>
          </tr>
        ))}
      </TableView>
    </figure>
  );
}

/** A small bar per day; hidden days are hatched. The numbers are in the title and the table view. */
export function Sparkline({
  label,
  days,
}: {
  label: string;
  days: { day: string; events: HealthCount }[];
}) {
  const max = Math.max(0, ...days.map((d) => countValue(d.events)));
  return (
    <span className="health-spark" role="img" aria-label={`${label}, per day`}>
      {days.map((d) => (
        <span
          key={d.day}
          className={d.events.fewerThan5 ? "health-spark__bar is-hidden" : "health-spark__bar"}
          title={`${d.day}: ${countText(d.events)}`}
          style={{
            height: d.events.fewerThan5
              ? "30%"
              : `${Math.max(4, barPercent(countValue(d.events), max))}%`,
          }}
        />
      ))}
    </span>
  );
}

/** Events per weekday and hour (UTC), one hue in 4 steps. */
export function HeatMap({ hours }: { hours: HealthHour[] }) {
  if (hours.length === 0) return <p className="admin-muted">Nothing in this range.</p>;
  const cell = new Map(hours.map((h) => [`${h.weekday}-${h.hour}`, h]));
  const max = Math.max(0, ...hours.map((h) => countValue(h.events)));
  return (
    <figure className="health-chart">
      <div
        className="health-heat"
        role="img"
        aria-label="Events per weekday and hour, UTC. The table view has the numbers."
      >
        <span />
        {Array.from({ length: 24 }, (_, h) => (
          <span key={h} className="health-heat__hour" aria-hidden="true">
            {h % 6 === 0 ? h : ""}
          </span>
        ))}
        {WEEKDAYS.map((day, i) => (
          <Fragment key={day}>
            <span className="health-heat__day" aria-hidden="true">
              {day}
            </span>
            {Array.from({ length: 24 }, (_, h) => {
              const found = cell.get(`${i + 1}-${h}`);
              const hidden = found?.events.fewerThan5 ?? false;
              const level = found && !hidden ? heatLevel(countValue(found.events), max) : 0;
              return (
                <span
                  key={`${day}-${h}`}
                  className={
                    hidden ? "health-heat__cell is-hidden" : `health-heat__cell level-${level}`
                  }
                  title={`${day} ${String(h).padStart(2, "0")}:00 UTC: ${found ? countText(found.events) : "0"}`}
                />
              );
            })}
          </Fragment>
        ))}
      </div>
      <TableView caption="Events per weekday and hour (UTC)" head={["Day", "Hour", "Events"]}>
        {hours.map((h) => (
          <tr key={`${h.weekday}-${h.hour}`}>
            <th scope="row">{WEEKDAYS[h.weekday - 1]}</th>
            <td>{String(h.hour).padStart(2, "0")}:00</td>
            <td>{countText(h.events)}</td>
          </tr>
        ))}
      </TableView>
    </figure>
  );
}

/** The table alternative, folded away until asked for. */
export function TableView({
  caption,
  head,
  children,
}: {
  caption: string;
  head: string[];
  children: ReactNode;
}) {
  return (
    <details className="health-table">
      <summary>Show as a table</summary>
      <div className="health-table__scroll">
        <table>
          <caption>{caption}</caption>
          <thead>
            <tr>
              {head.map((h, i) => (
                <th key={i} scope="col">
                  {h}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>{children}</tbody>
        </table>
      </div>
    </details>
  );
}

import { countText, eventLabel, METRIC_LABELS, metricText, vitalText } from "../../api/health";
import type {
  HealthDevices,
  HealthDifficulties,
  HealthFunnels,
  HealthOverview,
  HealthSpeed,
} from "../../api/types";
import { BarList, HeatMap, Sparkline, TableView } from "./Charts";

/** F62: the five System health views. Each gets data that has already loaded. */

export function OverviewView({ data }: { data: HealthOverview }) {
  return (
    <section aria-labelledby="health-overview-title">
      <h2 id="health-overview-title" className="health-h2">
        Today ({data.date}, UTC) against the usual
      </h2>
      <p className="admin-muted">
        The usual is the median of the whole day on the same weekday in the last 4 weeks. Today is
        so far.
      </p>
      <ul className="health-tiles">
        {data.metrics.map((m) => (
          <li key={m.key} className={m.outOfLine ? "health-tile is-out" : "health-tile"}>
            <span className="health-tile__label">{METRIC_LABELS[m.key]}</span>
            <strong className="health-tile__value">
              {metricText(m.key, m.today, m.fewerThan5)}
            </strong>
            <span className="health-tile__usual">Usual {metricText(m.key, m.usual)}</span>
            {m.outOfLine && <span className="health-badge">Out of line</span>}
          </li>
        ))}
      </ul>
    </section>
  );
}

export function FunnelsView({ data }: { data: HealthFunnels }) {
  return (
    <>
      {data.funnels.map((funnel) => (
        <section key={funnel.name} aria-labelledby={`funnel-${funnel.name}`}>
          <h2 id={`funnel-${funnel.name}`} className="health-h2">
            {funnel.name === "student" ? "Students" : "Lecturers"}: accounts at each step
          </h2>
          <BarList
            label={`${funnel.name === "student" ? "Student" : "Lecturer"} funnel`}
            valueHeading="Accounts"
            rows={funnel.steps.map((step) => ({
              key: step.event,
              label: eventLabel(step.event),
              value: step.accounts,
              note:
                step.dropOffPercent === null || step.dropOffPercent === undefined
                  ? undefined
                  : `${step.dropOffPercent.toFixed(1)} % stopped before this step`,
            }))}
          />
        </section>
      ))}
    </>
  );
}

export function DifficultiesView({ data }: { data: HealthDifficulties }) {
  if (data.items.length === 0)
    return <p className="admin-muted">No refusals or errors in this range.</p>;
  return (
    <section aria-labelledby="health-difficulties-title">
      <h2 id="health-difficulties-title" className="health-h2">
        Top refusal and error codes
      </h2>
      <ol className="health-codes">
        {data.items.map((item) => (
          <li key={`${item.event}-${item.code}`} className="health-code">
            <div>
              <code>{item.code}</code>
              <small>
                {eventLabel(item.event)}
                {item.screen ? ` · on ${item.screen}` : ""}
              </small>
            </div>
            <div className="health-code__numbers">
              <strong>{countText(item.events)}</strong>
              <small>{countText(item.accounts)} accounts</small>
            </div>
            <Sparkline label={item.code} days={item.trend} />
          </li>
        ))}
      </ol>
      <TableView
        caption="Top refusal and error codes"
        head={["Code", "Kind", "Screen", "Events", "Accounts"]}
      >
        {data.items.map((item) => (
          <tr key={`${item.event}-${item.code}`}>
            <th scope="row">{item.code}</th>
            <td>{eventLabel(item.event)}</td>
            <td>{item.screen ?? "—"}</td>
            <td>{countText(item.events)}</td>
            <td>{countText(item.accounts)}</td>
          </tr>
        ))}
      </TableView>
    </section>
  );
}

export function SpeedView({ data }: { data: HealthSpeed }) {
  return (
    <>
      <section aria-labelledby="health-vitals-title">
        <h2 id="health-vitals-title" className="health-h2">
          Web Vitals on users' devices (p95)
        </h2>
        <BarList
          label="Web Vitals p95 by device class"
          valueHeading="p95 (p50)"
          empty="No Web Vitals in this range."
          rows={data.vitals.map((v) => ({
            key: `${v.name}-${v.deviceClass}`,
            label: `${eventLabel(v.name)} · ${v.deviceClass}`,
            value: v.samples.fewerThan5 ? v.samples : (v.p95 ?? 0),
            text: v.samples.fewerThan5
              ? "fewer than 5"
              : `${vitalText(v.name, v.p95)} (p50 ${vitalText(v.name, v.p50)})`,
            note: `${countText(v.samples)} samples`,
          }))}
        />
      </section>
      <section aria-labelledby="health-routes-title">
        <h2 id="health-routes-title" className="health-h2">
          API time per route (p95, server-measured)
        </h2>
        <BarList
          label="API p95 per route"
          valueHeading="p95"
          empty="No API requests in this range."
          rows={data.routes.slice(0, 20).map((r) => ({
            key: `${r.method} ${r.route}`,
            label: `${r.method} ${r.route}`,
            value: r.p95Ms,
            text: `${r.p95Ms} ms`,
            note: `${r.requests.toLocaleString()} requests · p50 ${r.p50Ms} ms · max ${r.maxMs} ms`,
          }))}
        />
      </section>
      <section aria-labelledby="health-screens-title">
        <h2 id="health-screens-title" className="health-h2">
          Slowest screens (page load p95)
        </h2>
        <BarList
          label="Slowest screens"
          valueHeading="LCP p95"
          empty="No screen has page loads from 5 or more accounts in this range."
          rows={data.slowestScreens.map((s) => ({
            key: s.screen,
            label: s.screen,
            value: s.lcpP95 ?? 0,
            text: vitalText("vitals.lcp", s.lcpP95),
            note: `${countText(s.samples)} page loads`,
          }))}
        />
      </section>
    </>
  );
}

export function DevicesView({ data }: { data: HealthDevices }) {
  const share = (rows: HealthDevices["os"]) =>
    rows.map((r) => ({ key: r.name, label: r.name, value: r.accounts }));
  return (
    <>
      <ul className="health-tiles">
        <li className="health-tile">
          <span className="health-tile__label">Active accounts</span>
          <strong className="health-tile__value">{countText(data.activeAccounts)}</strong>
        </li>
        <li className="health-tile">
          <span className="health-tile__label">Accounts with notifications on</span>
          <strong className="health-tile__value">{countText(data.pushSubscribed)}</strong>
          <span className="health-tile__usual">Now, any range</span>
        </li>
      </ul>
      <section aria-labelledby="health-os-title">
        <h2 id="health-os-title" className="health-h2">
          Operating systems (accounts)
        </h2>
        <BarList
          label="Accounts per operating system"
          valueHeading="Accounts"
          rows={share(data.os)}
        />
      </section>
      <section aria-labelledby="health-browsers-title">
        <h2 id="health-browsers-title" className="health-h2">
          Browsers (accounts)
        </h2>
        <BarList label="Accounts per browser" valueHeading="Accounts" rows={share(data.browsers)} />
      </section>
      <section aria-labelledby="health-installed-title">
        <h2 id="health-installed-title" className="health-h2">
          Installed app or browser (accounts)
        </h2>
        <BarList
          label="Installed app or browser"
          valueHeading="Accounts"
          rows={data.installed.map((r) => ({
            key: r.name,
            label: r.name === "installed" ? "Installed app" : "Browser",
            value: r.accounts,
          }))}
        />
      </section>
      <section aria-labelledby="health-hours-title">
        <h2 id="health-hours-title" className="health-h2">
          Busiest hours (UTC)
        </h2>
        <HeatMap hours={data.hourly} />
      </section>
    </>
  );
}

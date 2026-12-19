import { clickLabel, countText, durationText, screenLabel, sharePercent } from "../../api/health";
import type { HealthVisits } from "../../api/types";
import { BarList, Sparkline, TableView } from "./Charts";

/** F71: visits, how people move through the app and which buttons they use (B54). */
export default function VisitsView({ data }: { data: HealthVisits }) {
  return (
    <>
      <ul className="health-tiles">
        <li className="health-tile">
          <span className="health-tile__label">Visits</span>
          <strong className="health-tile__value">{countText(data.visits)}</strong>
        </li>
        <li className="health-tile">
          <span className="health-tile__label">People</span>
          <strong className="health-tile__value">{countText(data.people)}</strong>
        </li>
        <li className="health-tile">
          <span className="health-tile__label">Screens per visit</span>
          <strong className="health-tile__value">{data.viewsPerVisit?.toFixed(1) ?? "—"}</strong>
        </li>
      </ul>
      <p className="admin-muted health-note">
        Signed-in people who share usage data. True numbers are higher. A new visit starts after 30
        minutes without changing screens.
      </p>
      <section aria-labelledby="health-visit-days-title">
        <h2 id="health-visit-days-title" className="health-h2">
          Visits per day (UTC)
        </h2>
        <figure className="health-chart">
          <Sparkline label="Visits" days={data.days} />
          <TableView caption="Visits per day" head={["Day", "Visits"]}>
            {data.days.map((d) => (
              <tr key={d.day}>
                <th scope="row">{d.day}</th>
                <td>{countText(d.events)}</td>
              </tr>
            ))}
          </TableView>
        </figure>
      </section>
      <section aria-labelledby="health-top-screens-title">
        <h2 id="health-top-screens-title" className="health-h2">
          Top screens
        </h2>
        <BarList
          label="Views per screen"
          valueHeading="Views"
          rows={data.screens.map((s) => ({
            key: s.screen,
            label: screenLabel(s.screen),
            value: s.views,
            note: `Typical time ${durationText(s.medianMs)} · visits end here ${sharePercent(s.endedVisits, data.visits)}`,
          }))}
        />
      </section>
      <section aria-labelledby="health-next-title">
        <h2 id="health-next-title" className="health-h2">
          What people do next
        </h2>
        <BarList
          label="Moves from one screen to the next"
          valueHeading="Times"
          rows={data.nextScreens.map((n) => ({
            key: `${n.from}>${n.to}`,
            label: `${screenLabel(n.from)} → ${screenLabel(n.to)}`,
            value: n.count,
          }))}
        />
      </section>
      <section aria-labelledby="health-clicks-title">
        <h2 id="health-clicks-title" className="health-h2">
          Most used buttons
        </h2>
        <BarList
          label="Taps per button"
          valueHeading="Taps"
          rows={data.clicks.map((c) => ({ key: c.name, label: clickLabel(c.name), value: c.count }))}
        />
      </section>
    </>
  );
}

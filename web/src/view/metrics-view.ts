import type { Metrics } from "../protocol";
import { byId, element } from "./dom";

const metricsRow = ({ instance, connections, sent, replayed, dropped }: Metrics): HTMLElement => {
  const name = element("th", instance, instance);
  name.scope = "row";
  const row = element("tr");
  row.append(
    name,
    ...[connections, sent, replayed, dropped].map((count) =>
      element("td", "", count.toLocaleString("en-US")),
    ),
  );
  return row;
};

export const renderMetrics = (rows: readonly Metrics[]): void =>
  byId("metrics-rows").replaceChildren(...rows.map(metricsRow));

import "./styles.css";
import {
  describeMetricsState,
  HIDDEN,
  NO_ORDER,
  noteForEvent,
  noteForOrderEnd,
  noteForOrderEvent,
  noteForPhase,
  noteForRawEnd,
  secondsLeft,
  type Note,
} from "./describe";
import { MetricsBoard } from "./metrics-board";
import { OrderBook } from "./order-book";
import { OrderLoader } from "./order-loader";
import { OrderSelection } from "./order-selection";
import { OrderStream } from "./order-stream";
import { fetchOrders } from "./orders-api";
import type { StreamEvent } from "./protocol";
import { RawStream } from "./raw-stream";
import { RawView } from "./raw-view";
import type { Query } from "./request";
import { PHASE, ResilientStream, type ConnectionState } from "./resilient-stream";
import {
  ACTIVITY_PATH,
  DASHBOARD_PATH,
  endpointOf,
  queryOf,
  STREAM,
  VIEW,
  type LogName,
  type StreamName,
} from "./streams";
import { ConnectionView } from "./view/connection-view";
import { byId, oncePerFrame, setText } from "./view/dom";
import { LabPanel } from "./view/lab-panel";
import { LogView } from "./view/log-view";
import { renderMetrics } from "./view/metrics-view";
import { bindOrderForm } from "./view/order-form";
import { OrdersView } from "./view/orders-view";
import { Picker } from "./view/picker";
import { bindTheme } from "./view/theme";
import { watchVisibility } from "./view/visibility";

const COUNTDOWN_INTERVAL_MS = 250;

const log = new LogView();
const addNote = (stream: LogName, note: Note | undefined): void => {
  if (note) log.addNote(stream, note);
};
const logPhase = (stream: StreamName, state: ConnectionState): void =>
  addNote(stream, noteForPhase(state, Date.now()));

/* The experiments decide how the streams below connect. */

const lab = new LabPanel(
  () => activity.state,
  () => applyChoices(),
);

/* The raw view reads the chosen stream once more, but only while it is shown. */

const raw = new RawView(
  new RawStream({
    onFrame: (frame) => log.addFrame(frame),
    onEnd: (end) => log.addNote(VIEW.raw, noteForRawEnd(end)),
  }),
  {
    clear: () => log.clear(VIEW.raw),
    addNote: (note) => log.addNote(VIEW.raw, note),
  },
);

const updateRaw = (): void => {
  const shown = viewPicker.current === VIEW.raw;
  const { orderId } = selection;
  raw.show(shown ? { stream: picker.current, orderId, choice: lab.choice } : undefined);
  setText(byId("stream-note"), shown ? "read with fetch, on a connection of its own" : "");
};

/* Orders: the list, and the stream of the selected one */

const orders = new OrderBook();
let loaded = false;

const showEndpoint = (): void => {
  const query = queryOf(picker.current, viewPicker.current, lab.choice);
  setText(byId("endpoint"), endpointOf(picker.current, selection.orderId, query));
  updateRaw();
};
const showStream = (): void => {
  log.show(viewPicker.current === VIEW.raw ? VIEW.raw : picker.current);
  showEndpoint();
};
const picker = new Picker(
  "stream-picker",
  [STREAM.activity, STREAM.order, STREAM.dashboard],
  showStream,
);
const viewPicker = new Picker("view-picker", [VIEW.events, VIEW.raw], showStream);

const ordersView = new OrdersView((orderId) => {
  select(orderId);
  picker.pick(STREAM.order);
});
const showOrders = oncePerFrame(() =>
  ordersView.render(orders.newestFirst(), selection.orderId, loaded),
);

const selection = new OrderSelection((orderId) => {
  log.clear(STREAM.order);
  return new OrderStream(orderId, queryOf(STREAM.order, VIEW.events, lab.choice), {
    onEvent: (event: StreamEvent, id: string) => {
      log.addEvent(STREAM.order, event, id);
      addNote(STREAM.order, noteForOrderEvent(event));
      orders.apply(event);
      showOrders();
    },
    onPhase: (state) => logPhase(STREAM.order, state),
    onEnd: (end) => log.addNote(STREAM.order, noteForOrderEnd(end)),
  });
});

const select = (orderId: string): void => {
  selection.select(orderId);
  showEndpoint();
  showOrders();
};

const loader = new OrderLoader(
  orders,
  {
    onLoaded: () => {
      loaded = true;
      showOrders();
    },
    onFailed: (retryMs) =>
      log.addNote(STREAM.activity, {
        text: `Could not load the orders. Trying again in ${secondsLeft(retryMs)} s.`,
        tone: "bad",
      }),
  },
  fetchOrders,
);

/* Streams that need no selection */

const connection = new ConnectionView();
const activityQuery = (): Query => queryOf(STREAM.activity, VIEW.events, lab.choice);
const activity = new ResilientStream(ACTIVITY_PATH, activityQuery(), {
  onEvent: (event, id) => {
    log.addEvent(STREAM.activity, event, id);
    addNote(STREAM.activity, noteForEvent(event));
    loader.receive(event);
    showOrders();
  },
  onPhase: (state) => {
    logPhase(STREAM.activity, state);
    if (state.phase === PHASE.live) lab.connected();
    connection.render(state);
  },
});

const metrics = new MetricsBoard();
const metricsState = byId("metrics-state");
const dashboard = new ResilientStream(
  DASHBOARD_PATH,
  {},
  {
    onEvent: (event, id) => {
      log.addEvent(STREAM.dashboard, event, id);
      metrics.receive(event, Date.now());
      renderMetrics(metrics.rows());
    },
    onPhase: (state) => {
      logPhase(STREAM.dashboard, state);
      setText(metricsState, describeMetricsState(state.phase, metricsState.textContent));
    },
  },
);

const showConnection = (): void => connection.render(activity.state);

/** Moves the open streams to the chosen instance and speed. */
const applyChoices = (): void => {
  activity.use(activityQuery());
  selection.use(queryOf(STREAM.order, VIEW.events, lab.choice));
  lab.render();
  showEndpoint();
};

bindTheme();
bindOrderForm(
  () => lab.publisher,
  ({ orderId }) => select(orderId),
);
log.addNote(STREAM.order, NO_ORDER);
log.addNote(VIEW.raw, NO_ORDER);
const showChoices = (): void => {
  applyChoices();
  showStream();
};
showChoices();
// Going back to the page restores the choices after this script, without a change event.
globalThis.addEventListener("pageshow", showChoices, { once: true });
showConnection();
// Keeps the countdown and the last event id up to date.
setInterval(showConnection, COUNTDOWN_INTERVAL_MS);

/* A hidden tab keeps only the activity stream, which leaves connections for the other tabs. */
watchVisibility({
  onHidden: () => {
    dashboard.pause();
    log.addNote(STREAM.dashboard, HIDDEN);
    raw.pause();
    if (selection.pause()) log.addNote(STREAM.order, HIDDEN);
  },
  onVisible: () => {
    dashboard.resume();
    selection.resume();
    raw.resume();
  },
});

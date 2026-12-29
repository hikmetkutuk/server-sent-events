import "./styles.css";
import {
  describeMetricsState,
  noteForEvent,
  noteForOrderEnd,
  noteForOrderEvent,
  noteForPhase,
  secondsLeft,
  type Note,
} from "./describe";
import { MetricsBoard } from "./metrics-board";
import { OrderBook } from "./order-book";
import { OrderLoader } from "./order-loader";
import { OrderSelection } from "./order-selection";
import { OrderStream } from "./order-stream";
import type { StreamEvent } from "./protocol";
import { ResilientStream, type ConnectionState } from "./resilient-stream";
import { ACTIVITY_PATH, DASHBOARD_PATH, endpointOf, STREAM, type StreamName } from "./streams";
import { ConnectionView } from "./view/connection-view";
import { byId, oncePerFrame, setText } from "./view/dom";
import { LogView } from "./view/log-view";
import { renderMetrics } from "./view/metrics-view";
import { bindOrderForm } from "./view/order-form";
import { OrdersView } from "./view/orders-view";
import { StreamPicker } from "./view/stream-picker";
import { bindTheme } from "./view/theme";
import { watchVisibility } from "./view/visibility";

const COUNTDOWN_INTERVAL_MS = 250;
const HIDDEN: Note = {
  text: "The tab was hidden, so the page closed this stream. It opens again with the tab.",
  tone: "info",
};

const log = new LogView();
const addNote = (stream: StreamName, note: Note | undefined): void => {
  if (note) log.addNote(stream, note);
};
const logPhase = (stream: StreamName, state: ConnectionState): void =>
  addNote(stream, noteForPhase(state, Date.now()));

/* Orders: the list, and the stream of the selected one */

const orders = new OrderBook();
let loaded = false;

const showEndpoint = (): void =>
  setText(byId("endpoint"), endpointOf(picker.current, selection.orderId));
const showStream = (): void => {
  log.show(picker.current);
  showEndpoint();
};
const picker = new StreamPicker(showStream);

const ordersView = new OrdersView((orderId) => {
  select(orderId);
  picker.pick(STREAM.order);
});
const showOrders = oncePerFrame(() =>
  ordersView.render(orders.newestFirst(), selection.orderId, loaded),
);

const selection = new OrderSelection((orderId) => {
  log.clear(STREAM.order);
  return new OrderStream(orderId, {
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

const loader = new OrderLoader(orders, {
  onLoaded: () => {
    loaded = true;
    showOrders();
  },
  onFailed: (retryMs) =>
    log.addNote(STREAM.activity, {
      text: `Could not load the orders. Trying again in ${secondsLeft(retryMs)} s.`,
      tone: "bad",
    }),
});

/* Streams that need no selection */

const connection = new ConnectionView();
const activity = new ResilientStream(ACTIVITY_PATH, {
  onEvent: (event, id) => {
    log.addEvent(STREAM.activity, event, id);
    addNote(STREAM.activity, noteForEvent(event));
    loader.receive(event);
    showOrders();
  },
  onPhase: (state) => {
    logPhase(STREAM.activity, state);
    connection.render(state);
  },
});

const metrics = new MetricsBoard();
const metricsState = byId("metrics-state");
const dashboard = new ResilientStream(DASHBOARD_PATH, {
  onEvent: (event, id) => {
    log.addEvent(STREAM.dashboard, event, id);
    metrics.receive(event, Date.now());
    renderMetrics(metrics.rows());
  },
  onPhase: (state) => {
    logPhase(STREAM.dashboard, state);
    setText(metricsState, describeMetricsState(state.phase, metricsState.textContent));
  },
});

const showConnection = (): void => connection.render(activity.state);

bindTheme();
bindOrderForm(({ orderId }) => select(orderId));
log.addNote(STREAM.order, { text: "Select an order to see its own stream.", tone: "info" });
showStream();
// Going back to the page restores the chosen stream after this script, without a change event.
globalThis.addEventListener("pageshow", showStream, { once: true });
showConnection();
// Keeps the countdown and the last event id up to date.
setInterval(showConnection, COUNTDOWN_INTERVAL_MS);

/* A hidden tab keeps only the activity stream, which leaves connections for the other tabs. */
watchVisibility({
  onHidden: () => {
    dashboard.pause();
    log.addNote(STREAM.dashboard, HIDDEN);
    if (selection.pause()) log.addNote(STREAM.order, HIDDEN);
  },
  onVisible: () => {
    dashboard.resume();
    selection.resume();
  },
});

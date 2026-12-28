import "./styles.css";
import { noteForEvent, noteForPhase, secondsLeft } from "./describe";
import { OrderBook } from "./order-book";
import { OrderLoader } from "./order-loader";
import { ResilientStream, type ConnectionState } from "./resilient-stream";
import { ConnectionView } from "./view/connection-view";
import { oncePerFrame } from "./view/dom";
import { LogView } from "./view/log-view";
import { renderOrders } from "./view/orders-view";
import { bindTheme } from "./view/theme";

const COUNTDOWN_INTERVAL_MS = 250;

const log = new LogView();
const connection = new ConnectionView();
const orders = new OrderBook();
let loaded = false;
const showOrders = oncePerFrame(() => renderOrders(orders.newestFirst(), loaded));

const loader = new OrderLoader(orders, {
  onLoaded: () => {
    loaded = true;
    showOrders();
  },
  onFailed: (retryMs) =>
    log.addNote({
      text: `Could not load the orders. Trying again in ${secondsLeft(retryMs)} s.`,
      tone: "bad",
    }),
});

const activity = new ResilientStream("/api/stream/activity", {
  onEvent: (event, id) => {
    log.addEvent(event, id);
    const note = noteForEvent(event);
    if (note) log.addNote(note);
    loader.receive(event);
    showOrders();
  },
  onPhase: (state: ConnectionState) => {
    const note = noteForPhase(state, Date.now());
    if (note) log.addNote(note);
    connection.render(state);
  },
});

const showConnection = (): void => connection.render(activity.state);

bindTheme();
showConnection();
// Keeps the countdown and the last event id up to date.
setInterval(showConnection, COUNTDOWN_INTERVAL_MS);

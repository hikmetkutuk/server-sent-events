import { describeConnection, linkOf, type Link } from "../describe";
import type { ConnectionState, Phase } from "../resilient-stream";
import { byId, setText } from "./dom";

const READY_STATES = ["CONNECTING", "OPEN", "CLOSED"];
const PROXY = "Nginx";

const LINK_STATES: Record<Phase, string> = {
  connecting: "connecting",
  live: "open",
  lost: "connecting",
  refused: "closed",
};

const LINK_NOTES: Record<Link, string> = { live: "connected", wanted: "requested", idle: "" };

/** Shows the path from the browser to the instance, and the numbers behind it. */
export class ConnectionView {
  readonly #route = byId("route");
  readonly #hop = byId("hop");
  readonly #branches = byId("branches");
  readonly #headline = byId("headline");
  readonly #countdown = byId("countdown");
  readonly #readyState = byId("ready-state");
  readonly #lastId = byId("last-id");
  readonly #reconnects = byId("reconnects");
  readonly #replayed = byId("replayed");

  render(state: ConnectionState): void {
    const { headline, countdown } = describeConnection(state, Date.now());
    this.#route.dataset["state"] = LINK_STATES[state.phase];
    setText(this.#headline, headline);
    setText(this.#countdown, countdown);
    setText(this.#readyState, READY_STATES[state.readyState] ?? "");
    setText(this.#lastId, state.lastEventId || "none yet");
    setText(this.#reconnects, String(state.reconnects));
    setText(this.#replayed, String(state.replayed));
    this.#renderPath(state);
  }

  #renderPath(state: ConnectionState): void {
    const { instance } = state;
    const branches = [...this.#branches.querySelectorAll<HTMLElement>("[data-instance]")];
    for (const branch of branches) {
      const link = linkOf(branch.dataset["instance"], state);
      branch.dataset["link"] = link;
      const note = branch.querySelector<HTMLElement>(".branch-note");
      if (note) setText(note, LINK_NOTES[link]);
    }
    if (instance === undefined) return;
    // Started without Compose, there is one instance with another name and no proxy.
    const proxied = branches.some((branch) => branch.dataset["instance"] === instance);
    this.#branches.hidden = !proxied;
    setText(this.#hop, proxied ? PROXY : instance);
  }
}

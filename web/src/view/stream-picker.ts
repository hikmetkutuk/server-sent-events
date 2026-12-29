import { STREAM, type StreamName } from "../streams";
import { byId } from "./dom";

/** The choice of the stream that the log shows. */
export class StreamPicker {
  readonly #inputs = [...byId("stream-picker").querySelectorAll("input")];
  readonly #onChange: () => void;

  constructor(onChange: () => void) {
    this.#onChange = onChange;
    for (const input of this.#inputs) input.addEventListener("change", onChange);
  }

  get current(): StreamName {
    const checked = this.#inputs.find((input) => input.checked)?.value;
    return Object.values(STREAM).find((name) => name === checked) ?? STREAM.activity;
  }

  pick(stream: StreamName): void {
    for (const input of this.#inputs) input.checked = input.value === stream;
    // Only the user's own choice fires a change event.
    this.#onChange();
  }
}

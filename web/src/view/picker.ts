import { byId } from "./dom";

/** A group of radio buttons with the given values. */
export class Picker<Value extends string> {
  readonly #inputs: HTMLInputElement[];
  readonly #values: readonly [Value, ...Value[]];
  readonly #onChange: () => void;

  constructor(id: string, values: readonly [Value, ...Value[]], onChange: () => void) {
    this.#inputs = [...byId(id).querySelectorAll("input")];
    this.#values = values;
    this.#onChange = onChange;
    for (const input of this.#inputs) input.addEventListener("change", onChange);
  }

  get current(): Value {
    const checked = this.#inputs.find((input) => input.checked)?.value;
    return this.#values.find((value) => value === checked) ?? this.#values[0];
  }

  pick(value: Value): void {
    for (const input of this.#inputs) input.checked = input.value === value;
    // Only the user's own choice fires a change event.
    this.#onChange();
  }
}

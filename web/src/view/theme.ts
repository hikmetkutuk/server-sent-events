import { byId, setText } from "./dom";

const LIGHT = "light";
const DARK = "dark";

type Theme = typeof LIGHT | typeof DARK;

const opposite = (theme: Theme): Theme => (theme === DARK ? LIGHT : DARK);

/** Follows the system until the user chooses a theme with the button. */
export const bindTheme = (): void => {
  const button = byId("theme");
  const system = matchMedia("(prefers-color-scheme: dark)");
  let chosen: Theme | undefined;

  const current = (): Theme => chosen ?? (system.matches ? DARK : LIGHT);
  const label = (): void => setText(button, `Use ${opposite(current())} theme`);

  button.addEventListener("click", () => {
    chosen = opposite(current());
    document.documentElement.dataset["theme"] = chosen;
    label();
  });
  system.addEventListener("change", label);
  label();
};

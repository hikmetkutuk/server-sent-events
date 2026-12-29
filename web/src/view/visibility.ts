export interface VisibilityListener {
  onHidden(): void;
  onVisible(): void;
}

/** Also reports a tab that starts in the background. */
export const watchVisibility = ({ onHidden, onVisible }: VisibilityListener): void => {
  document.addEventListener("visibilitychange", () => (document.hidden ? onHidden() : onVisible()));
  if (document.hidden) onHidden();
};

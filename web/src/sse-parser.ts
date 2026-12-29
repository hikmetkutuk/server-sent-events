const LINE_END = /\r\n|\r|\n/;

/** The lines between two blank lines, exactly as they were sent. */
export type Frame = readonly string[];

/** Splits the text of an event stream into frames, however the network cut it into chunks. */
export class SseParser {
  #rest = "";
  #lines: string[] = [];

  /** Returns the frames that this chunk completes. */
  push(chunk: string): Frame[] {
    const text = this.#rest + chunk;
    // The line feed of a CRLF may still be on its way.
    const held = text.endsWith("\r") ? "\r" : "";
    const lines = text.slice(0, text.length - held.length).split(LINE_END);
    this.#rest = (lines.pop() ?? "") + held;

    const frames: Frame[] = [];
    for (const line of lines) {
      if (line !== "") {
        this.#lines.push(line);
      } else if (this.#lines.length > 0) {
        frames.push(this.#lines);
        this.#lines = [];
      }
    }
    return frames;
  }
}

/** A line that starts with a colon is a comment, which EventSource never shows. */
export const isComment = (line: string): boolean => line.startsWith(":");

/** Separates the field name from the rest of the line. The name of a comment is empty. */
export const splitField = (line: string): { field: string; rest: string } => {
  const colon = line.indexOf(":");
  const end = colon === -1 ? line.length : colon;
  return { field: line.slice(0, end), rest: line.slice(end) };
};

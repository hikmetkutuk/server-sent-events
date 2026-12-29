import type { ConnectionState } from "./resilient-stream";
import { instanceQuery, post, withQuery } from "./request";

const LAB_PATH = "/api/lab";
const ANNOUNCEMENTS_PATH = "/api/announcements";

export const announce = async (text: string, instance: string | undefined): Promise<void> => {
  await post(withQuery(ANNOUNCEMENTS_PATH, instanceQuery(instance)), { text });
};

export const publishBurst = async (count: number, instance: string | undefined): Promise<void> => {
  await post(withQuery(`${LAB_PATH}/burst`, instanceQuery(instance)), { count });
};

/**
 * Only the instance that serves the connection knows it, so the request has to go there. Returns
 * false when there is no connection to drop.
 */
export const dropConnection = async ({
  connectionId,
  instance,
}: Pick<ConnectionState, "connectionId" | "instance">): Promise<boolean> => {
  if (connectionId === undefined || instance === undefined) return false;
  await post(withQuery(`${LAB_PATH}/connections/${connectionId}/drop`, instanceQuery(instance)));
  return true;
};

/** Fails while the instance is stopped: Nginx has no backup for this request. */
export const switchAutoTraffic = async (enabled: boolean, instance: string): Promise<void> => {
  await post(withQuery(`${LAB_PATH}/auto-traffic`, instanceQuery(instance)), { enabled });
};

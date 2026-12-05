import type { Snapshot, RemoteEvent } from "./types";
export function applyEvent(
  current: Snapshot,
  event: RemoteEvent,
): { state: Snapshot; refresh: boolean } {
  if (event.v !== 1 || event.epoch !== current.epoch)
    return { state: current, refresh: true };
  if (event.type === "sync.ready") return { state: current, refresh: true };
  if (event.sequence <= current.sequence)
    return { state: current, refresh: false };
  if (event.sequence !== current.sequence + 1)
    return { state: current, refresh: true };
  const next = { ...current, sequence: event.sequence };
  switch (event.type) {
    case "catalog.updated":
      return {
        state: { ...next, catalogRevision: (current.catalogRevision || 0) + 1 },
        refresh: false,
      };
    case "library.updated":
      return { state: next, refresh: true };
    case "library.progress": {
      const { hash, fileId, position, duration, updatedAt } = event.data as {
        hash: string; fileId: number; position: number; duration: number; updatedAt: number;
      };
      next.library = current.library.map((item) => {
        const index = item.files.findIndex((file) => (file.hash || item.hash) === hash && file.id === fileId);
        if (index < 0 || (item.files[index].updatedAt ?? 0) > updatedAt) return item;
        const fraction = Math.min(1, duration > 0 ? position / duration : 0);
        const files = item.files.slice();
        files[index] = { ...files[index], position, duration, updatedAt, watchedFraction: fraction >= .95 ? 1 : fraction };
        const newest = files.every((file) => (file.updatedAt ?? 0) <= updatedAt);
        return { ...item, files, ...(newest ? { position, duration, lastFileId: fileId } : {}) };
      });
      break;
    }
    case "settings.updated": {
      const settings = event.data as Snapshot["settings"];
      // The HTTP snapshot can include a write whose WebSocket event is still in flight.
      if (settings.revision >= current.settings.revision) next.settings = settings;
      break;
    }
    case "privacy.updated":
      next.telemetryConsent = event.data as Snapshot["telemetryConsent"];
      break;
    case "playback.updated":
      next.playback = event.data as Snapshot["playback"];
      break;
    case "torrserver.updated":
      next.server = event.data as Snapshot["server"];
      break;
    case "updates.updated":
      next.updates = event.data as Snapshot["updates"];
      break;
    case "operation.updated":
      break;
    default:
      return { state: current, refresh: true };
  }
  return { state: next, refresh: false };
}

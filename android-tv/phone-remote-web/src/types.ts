export interface Metadata {
  provider: string;
  id: string;
  title: string;
  originalTitle: string;
  year: number | null;
  kind: "Movie" | "Tv";
  overview: string;
  poster: string;
  backdrop: string;
  rating: number;
  genres: string;
  runtime: number;
}
export interface VideoFile {
  hash?: string;
  source?: string;
  position?: number;
  duration?: number;
  watchedFraction?: number;
  updatedAt?: number;
  id: number;
  path: string;
  length: number;
}
export interface LibraryItem {
  torrentHashes?: string[];
  hash: string;
  title: string;
  sourceTitle: string;
  addedAt: number;
  metadata: Metadata | null;
  position: number;
  duration: number;
  lastFileId: number;
  files: VideoFile[];
}
export interface ExternalSearchSource {
  configured?: boolean;
  enabled?: boolean;
  url?: string;
  key?: string;
  keyConfigured?: boolean;
  backupUrl?: string;
  backupKey?: string;
  backupKeyConfigured?: boolean;
  timeoutMs?: number;
}
export interface Settings {
  externalSearch?: Record<string, ExternalSearchSource>;
  revision: number;
  jackettEnabled: boolean;
  jackettUrl: string;
  jackettKeyConfigured: boolean;
  metadataOrder: string[];
  aniListEnabled: boolean;
  language: string;
  resume: boolean;
  audioLanguage: string;
  subtitleLanguage: string;
  uiLanguage: string;
  updateRepository: string;
  torrServerUrl: string;
  useLocalServer: boolean;
  port: number;
  startOnBoot: boolean;
  lanAccess: boolean;
  uiTheme: string;
  uiAccent: string;
  uiScalePercent: number;
  animationsEnabled: boolean;
  uiSoundsEnabled: boolean;
  showNavigationHints: boolean;
  playerMode: string;
  externalPlayer: string;
  groupSeriesBySeason?: boolean;
  builtInPlayer: PlayerPreferences;
  torrentSearch: SearchOptions;
  catalogNetwork: CatalogNetworkSettings;
  performance?: PerformanceSettings;
}
export interface PerformanceSettings {
  profile: string;
  torrentCacheMb: number;
  imageCacheMb: number;
  motion: string;
  effects: string;
  preload: boolean;
  background: string;
}
export interface CatalogNetworkSettings {
  route: "Direct" | "Auto" | "Proxy";
  source: "Tmdb" | "Cub" | "Auto";
  showFavorites: boolean;
  showWatchLater: boolean;
  posterLanguage?: "Auto" | "Russian" | "English" | "Original" | "Unspecified";
  apiProxy: string;
  imageMirrors: string[];
  cubUrl: string;
  cubTokenConfigured: boolean;
  cubToken?: string;
}
export interface Server {
  local: boolean;
  connection: "Connecting" | "Connected" | "Unavailable" | "Error";
  version: string;
  process: string;
  error: string;
}
export interface Playback {
  active: boolean;
  stopping?: boolean;
  identity: string;
  title: string;
  playing: boolean;
  buffering: boolean;
  playWhenReady: boolean;
  ended: boolean;
  seekable: boolean;
  position: number;
  duration: number;
  error: boolean;
  tracks: {
    id: string;
    type: "audio" | "subtitle";
    label: string;
    selected: boolean;
  }[];
}
export interface Updates {
  busy: boolean;
  message: string;
  serverVersion: string;
  availableVersion: string;
  releaseTitle: string;
  releaseDate: string;
  releaseNotes: string;
  assetSize: number;
  lastCheck: number;
  autoCheck: boolean;
  autoDownload: boolean;
  installing: boolean;
  failed: boolean;
  progress: { bytes: number; total: number; bytesPerSecond: number } | null;
  downloaded: boolean;
}
export interface Operation {
  id: string;
  requestId: string;
  type: string;
  status: "running" | "completed" | "failed" | "cancelled";
  error: string;
  conflict: boolean;
  result: unknown;
}
export interface Snapshot {
  v: 1;
  epoch: string;
  sequence: number;
  csrf: string;
  device: { name: string; appVersion: string; buildDate?: string };
  settings: Settings;
  library: LibraryItem[];
  server: Server;
  playback: Playback;
  updates: Updates;
  telemetryConsent?: "Loading" | "Unasked" | "Enabled" | "Disabled";
  operations: Operation[];
  searchProviders: { id: string; name: string }[];
  catalogRevision?: number;
}
export interface RemoteEvent {
  v: number;
  epoch: string;
  sequence: number;
  type: string;
  data?: unknown;
}
export type Command =
  | "catalog.browse"
  | "catalog.details"
  | "catalog.related"
  | "catalog.lists"
  | "catalog.toggle"
  | "settings.players"
  | "library.magnet"
  | "server.lan"
  | "search"
  | "search.view"
  | "search.cancel"
  | "settings.testSearchSource"
  | "library.add"
  | "library.sync"
  | "library.clear"
  | "library.remove"
  | "library.files"
  | "library.season"
  | "library.play"
  | "metadata.refresh"
  | "metadata.reset"
  | "metadata.rename"
  | "metadata.search"
  | "metadata.select"
  | "settings.update"
  | "settings.testJackett"
  | "settings.clearMetadataCache"
  | "settings.licenses"
  | "privacy.choose"
  | "privacy.preview"
  | "privacy.reset"
  | "server.connect"
  | "server.boot"
  | "server.start"
  | "server.stop"
  | "server.restart"
  | "server.check"
  | "server.diagnose"
  | "engine.get"
  | "engine.save"
  | "engine.reset"
  | "playback.command"
  | "updates.server"
  | "updates.check"
  | "updates.download"
  | "updates.install"
  | "updates.cancel"
  | "updates.preferences";
export interface TorrentResult {
  quality?: string;
  release?: {
    audioLanguages: string[];
    subtitleLanguages: string[];
    studios: string[];
    seasons: number[];
    episodes: number[];
    details: string;
    translations?: string[];
  };
  sourceIds?: string[];
  sourceNames?: string[];
  publishedAt?: number | null;
  handle: string;
  title: string;
  size: number | null;
  seeds: number | null;
  peers: number | null;
  tracker: string;
  russianRank?: number;
  metadata: Metadata | null;
}
export interface MetadataChoice {
  handle: string;
  metadata: Metadata;
}
export interface Engine {
  address: string;
  version: string;
  canReset: boolean;
  fields: {
    key: string;
    label: string;
    hint: string;
    labelRu: string;
    labelEn: string;
    hintRu: string;
    hintEn: string;
    value: string;
    boolean: boolean;
    min: number;
    max: number;
  }[];
}

export interface PlayerPreferences {
  speed: number;
  aspect: string;
  decoder: string;
  matchFrameRate: boolean;
  skipSilence: boolean;
  autoNextEpisode?: boolean;
  subtitleMargin: number;
  subtitleSize: number;
  subtitleColor: string;
  subtitleBackground: boolean;
  subtitleBold: boolean;
  embeddedSubtitleStyle: boolean;
}
export interface SearchOptions {
  sources?: string[] | null;
  resolutions: string[];
  formats: string[];
  minBytes: number;
  maxBytes: number;
  minSeeds: number;
  hideZero: boolean;
  timeout: number;
  titleMode: string;
  preferRussian?: boolean;
  preferredTitleLanguages?: string[];
}
export interface CatalogItem {
  id: number;
  mediaType: "Movie" | "Tv";
  key: string;
  title: string;
  originalTitle: string;
  poster: string;
  backdrop: string;
  year: number | null;
  rating: number;
  favorite?: boolean;
  watchLater?: boolean;
  partial?: boolean;
  stale?: boolean;
  overview?: string;
  genres?: string[];
  runtime?: number;
  cast?: string[];
  directors?: string[];
  seasons?: number;
  episodes?: number;
  status?: string;
}
export interface CatalogPage {
  items: CatalogItem[];
  page: number;
  totalPages: number;
  partial?: boolean;
  stale?: boolean;
}
export interface SearchPreset {
  query: string;
  filter?: string;
  originalTitle?: string;
  year?: number | null;
  tmdbId?: number;
}

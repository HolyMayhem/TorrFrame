import { t } from "../i18n";
import { Fragment, useEffect, useRef, useState } from "react";
import { useAction, type Actions } from "../actions";
import type { LibraryItem, MetadataChoice, VideoFile } from "../types";
import { CatalogImage } from "./CatalogImage";
import { Button, Icon, Panel, Poster, Sheet, size, time } from "./Ui";
type Season = {
  number: number | null;
  episodeCount: number;
  watchedCount: number;
  progress: number;
  poster?: string;
  hasHistory: boolean;
  entries: { hash: string; id: number; episodes: number[] }[];
};
type EpisodeArt = { title: string; still: string; runtime: number | null };
type SeasonArt = { poster: string; episodes: Record<string, EpisodeArt> };
type FileView = {
  files: VideoFile[];
  preferredId: number | null;
  preferredHash: string | null;
  canGroupBySeasons?: boolean;
  seasons?: Season[];
};
const fileKey = (file: { hash?: string; id: number }) => `${file.hash ?? ""}:${file.id}`;
function seasonTitle(number: number | null) {
  if (number === null) return t("Без сезона", "Unknown season");
  if (number === 0) return t("Спецвыпуски", "Specials");
  return t(`Сезон ${number}`, `Season ${number}`);
}
function episodeTitle(episodes: number[]) {
  if (episodes.length === 0) return undefined;
  if (episodes.length === 1) return t(`Серия ${episodes[0]}`, `Episode ${episodes[0]}`);
  const consecutive = episodes.every((value, index) => value === episodes[0] + index);
  const numbers = consecutive ? `${episodes[0]}–${episodes[episodes.length - 1]}` : episodes.join(", ");
  return t(`Серии ${numbers}`, `Episodes ${numbers}`);
}
export function FilmDetails({
  item,
  actions,
  close,
}: {
  item: LibraryItem;
  actions: Actions;
  close: () => void;
}) {
  const [fileView, setFileView] = useState<FileView | null>(null),
    [season, setSeason] = useState<Season | null>(null),
    [allEpisodes, setAllEpisodes] = useState(false),
    [seasonArt, setSeasonArt] = useState<Record<number, SeasonArt>>({}),
    [showFiles, setShowFiles] = useState(false),
    [loadFailed, setLoadFailed] = useState(false),
    [editing, setEditing] = useState(false),
    [title, setTitle] = useState(item.title),
    [query, setQuery] = useState(item.title),
    [provider, setProvider] = useState(item.metadata?.provider || "OMDb"),
    [kind, setKind] = useState(item.metadata?.kind || "Movie"),
    [choices, setChoices] = useState<MetadataChoice[] | null>(null);
  const { run, busy, disabled } = useAction(actions);
  const markDraft = actions.remote.setDraftDirty;
  const renamed = editing && title !== item.title;
  useEffect(() => {
    markDraft("metadata-title", renamed);
    return () => markDraft("metadata-title", false);
  }, [renamed, markDraft]);
  const groupingEnabled = actions.remote.state?.settings.groupSeriesBySeason ?? true;
  const shouldLoadFiles = item.files.length >= 2;
  const grouped = groupingEnabled && fileView?.seasons != null;
  const { command, connected } = actions.remote;
  const posterLanguage = actions.remote.state?.settings.catalogNetwork?.posterLanguage;
  const catalogLanguage = actions.remote.state?.settings.language;
  const activeSeason = season?.number;
  const loadedSeasons = useRef(new Set<number>());
  useEffect(() => {
    loadedSeasons.current.clear();
    setSeasonArt({});
  }, [item.hash, catalogLanguage, posterLanguage]);
  useEffect(() => {
    if (!grouped || !connected || item.metadata?.kind !== "Tv" || activeSeason == null || allEpisodes || loadedSeasons.current.has(activeSeason)) return;
    let active = true;
    void command<SeasonArt>("library.season", { hash: item.hash, number: activeSeason }).then(
      (value) => {
        if (!active) return;
        loadedSeasons.current.add(activeSeason);
        setSeasonArt(previous => ({ ...previous, [activeSeason]: value }));
      },
      () => {},
    );
    return () => { active = false; };
  }, [grouped, connected, command, item.hash, item.metadata?.kind, activeSeason, allEpisodes, catalogLanguage, posterLanguage]);
  useEffect(() => {
    setLoadFailed(false);
    if (!shouldLoadFiles || !connected) return;
    let active = true;
    void command<FileView>("library.files", { hash: item.hash }).then(
      (value) => { if (active) setFileView(value); },
      () => { if (active) setLoadFailed(true); },
    );
    return () => { active = false; };
  }, [groupingEnabled, connected, command, item.hash, shouldLoadFiles, item.files.length, catalogLanguage, posterLanguage]);
  const watch = async () => {
    const response = await run<FileView>("library.files", { hash: item.hash });
    if (!response) return;
    const preferred = response.files.find(
      (file) => file.id === response.preferredId && (!response.preferredHash || file.hash === response.preferredHash),
    );
    if (preferred) await play(preferred);
    else { setFileView(response); setShowFiles(true); setLoadFailed(false); }
  };
  const play = async (file: VideoFile) => {
    const response = await run("library.play", {
      hash: file.hash || item.hash,
      fileId: file.id,
    });
    if (response) {
      actions.notify(t("Открываем плеер на телевизоре."));
      if (!grouped) setShowFiles(false);
    }
  };
  const remove = async () => {
    if (
      await actions.confirm(
        t("Удалить фильм?"),
        t("Все раздачи этого фильма и их история просмотра будут удалены из медиатеки.", "All torrents for this title and their playback history will be removed from the library."),
      )
    ) {
      const response = await run("library.remove", {
        hash: item.hash,
        confirmed: true,
      });
      if (response) close();
    }
  };
  const lookup = async () => {
    const response = await run<{ items: MetadataChoice[] }>("metadata.search", {
      query,
      provider,
      kind,
    });
    if (response) setChoices(response.items);
  };
  return (
    <Sheet title={editing ? t("Метаданные") : item.title} close={close}>
      {!editing ? (
        <>
          <div className="film-detail">
            <Poster metadata={item.metadata} title={item.title} />
            <div>
              <span className="eyebrow">{t("В ВАШЕЙ КОЛЛЕКЦИИ")} </span>
              <h2>{item.title}</h2>
              <p>
                {[
                  item.metadata?.year,
                  item.metadata?.rating
                    ? `★ ${item.metadata.rating.toFixed(1)}`
                    : null,
                  item.metadata?.runtime
                    ? t("{v0} мин", { v0: item.metadata.runtime })
                    : null,
                ]
                  .filter(Boolean)
                  .join(" · ")}
              </p>
              <small>{item.metadata?.genres}</small>
              {item.position > 0 && (
                <p className="muted">
                  {t("Просмотрено")} {time(item.position)}
                </p>
              )}
            </div>
          </div>
          <p className="overview">
            {item.metadata?.overview || item.sourceTitle}
          </p>
          <Button
            kind="wide"
            disabled={disabled}
            onClick={() => void watch()}
          >
            <Icon name="play" />{" "}
            {item.position > 30000
              ? t("Продолжить на TV")
              : t("Смотреть на TV")}
          </Button>
          {shouldLoadFiles && !fileView && connected && (
            loadFailed ? <Button disabled={disabled} onClick={() => void run<FileView>("library.files", { hash: item.hash })
              .then((response) => { if (response) { setFileView(response); setLoadFailed(false); } })}>
              {t("Загрузить файлы", "Load files")}
            </Button> : <p className="muted" role="status">{t("Загрузка…", "Loading…")}</p>
          )}
          {fileView && (grouped || showFiles || shouldLoadFiles) && (
            <Panel title={grouped ? t("Серии и сезоны", "Episodes and seasons") : t("Выберите видео")}>
              {grouped && <div className="library-season-tabs" aria-label={t("Вид эпизодов", "Episode view")}>
                <button aria-pressed={!allEpisodes} onClick={() => setAllEpisodes(false)}>{t("Сезоны", "Seasons")}</button>
                <button aria-pressed={allEpisodes} onClick={() => setAllEpisodes(true)}>{t("Серии", "Episodes")}</button>
              </div>}
              {grouped && !allEpisodes && (
                <div className="library-season-grid">
                  {fileView.seasons?.map((row) => {
                    const poster = (row.number != null ? seasonArt[row.number]?.poster : "") || row.poster;
                    return <button className="file-row library-season-card" aria-pressed={season?.number === row.number}
                      key={row.number ?? "unknown"} onClick={() => setSeason(row)}>
                      {poster && <span className="library-season-poster"><CatalogImage src={poster} /></span>}
                      <span className="file-info">
                        <strong>{seasonTitle(row.number)}</strong>
                        <small>{row.episodeCount > 0
                          ? t(`Серий: ${row.episodeCount}`, `Episodes: ${row.episodeCount}`)
                          : t(`Файлов: ${row.entries.length}`, `Files: ${row.entries.length}`)}</small>
                        {row.episodeCount > 0 && <>
                          <small>{t(`Просмотрено ${row.watchedCount}`, `${row.watchedCount} watched`)}</small>
                          <progress className="file-progress" value={row.progress} max={1}
                            aria-label={t("Прогресс сезона", "Season progress")} />
                        </>}
                      </span>
                    </button>;
                  })}
                </div>
              )}
              {(!grouped || allEpisodes || season) && (() => {
                const liveFiles = new Map(item.files.map((file) => [fileKey(file), file]));
                const files = new Map(fileView.files.map((file) => [fileKey(file), liveFiles.get(fileKey(file)) ?? file]));
                const displayed = allEpisodes ? fileView.seasons ?? [] : fileView.seasons?.filter(row => row.number === season?.number) ?? [];
                const rows = grouped ? displayed.flatMap(row => row.entries.flatMap((entry, index) => {
                  const file = files.get(fileKey(entry));
                  const art = row.number != null && entry.episodes.length === 1 ? seasonArt[row.number]?.episodes[entry.episodes[0]] : undefined;
                  return file ? [{ file, label: episodeTitle(entry.episodes), art, heading: index === 0 ? seasonTitle(row.number) : undefined }] : [];
                })) : [...files.values()].map((file) => ({ file, label: undefined, heading: undefined, art: undefined }));
                return rows.map(({ file, label, art, heading }) => (
                  <Fragment key={fileKey(file)}>
                  {heading && <h3 className="library-season-heading">{heading}</h3>}
                  <button className="file-row" disabled={disabled} onClick={() => void play(file)}>
                    {art?.still && <span className="library-episode-still"><CatalogImage src={art.still} /></span>}
                    <span className="file-info">
                      {label && <strong>{[label, art?.title].filter(Boolean).join(" · ")}</strong>}
                      {art?.runtime && <small>{t(`${art.runtime} мин`, `${art.runtime} min`)}</small>}
                      <span>{file.path}</span>
                      <small className="muted">{file.source === "Jackett" ? "via Jackett" : file.source === "TorrentSearch" ? "via TorrentSearch" : file.source === "Manual" ? t("Вручную", "Manual") : t("Источник не сохранён", "Source not recorded")}</small>
                      {grouped && (file.position ?? 0) > 0 && <small>{file.watchedFraction === 1
                        ? t("Просмотрено", "Watched") : t("Просмотр начат", "In progress")}</small>}
                      {(file.duration || 0) > 0 && <progress className="file-progress" max={1} value={file.watchedFraction || 0} aria-label={t("Просмотрено", "Watched")} />}
                    </span>
                    <small>{size(file.length)}</small>
                    <Icon name="play" size={18} />
                  </button>
                  </Fragment>
                ));
              })()}
              {fileView.files.length === 0 && <p className="muted">{t("Поддерживаемых видеофайлов не найдено.")}</p>}
            </Panel>
          )}
          <div className="detail-actions">
            <Button
              disabled={disabled}
              onClick={() => {
                actions.searchFor(item.title, {
                  filter: item.metadata?.kind === "Tv" ? "TV Shows" : "Movies",
                  originalTitle: item.metadata?.originalTitle,
                  year: item.metadata?.year,
                  tmdbId:
                    item.metadata?.provider === "TMDB" &&
                    Number(item.metadata.id) > 0
                      ? Number(item.metadata.id)
                      : undefined,
                });
                close();
              }}
            >
              <Icon name="search" size={18} />
              {t("Раздачи")}{" "}
            </Button>
            <Button onClick={() => setEditing(true)}>{t("Метаданные")} </Button>
            <Button
              kind="danger"
              disabled={disabled}
              onClick={() => void remove()}
            >
              <Icon name="trash" size={18} />
              {t("Удалить")}{" "}
            </Button>
          </div>
        </>
      ) : (
        <>
          <button className="text-button" onClick={() => setEditing(false)}>
            <Icon name="back" size={16} />
            {t("Карточка фильма")}{" "}
          </button>
          <Panel title={t("Название в медиатеке")}>
            <label className="field">
              {t("Название")}{" "}
              <input
                maxLength={250}
                value={title}
                onChange={(e) => setTitle(e.target.value)}
              />
            </label>
            <Button
              disabled={disabled || !title.trim()}
              onClick={() =>
                void run("metadata.rename", { hash: item.hash, title }).then(
                  (result) => {
                    if (result) actions.notify(t("Название сохранено."));
                  },
                )
              }
            >
              {t("Сохранить название")}{" "}
            </Button>
          </Panel>
          <Panel title={t("Найти правильный фильм")}>
            <label className="field">
              {t("Название для поиска")}{" "}
              <input
                maxLength={250}
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                enterKeyHint="search"
              />
            </label>
            <div className="field-grid">
              <label className="field">
                {t("Источник")}{" "}
                <select
                  value={provider}
                  onChange={(e) => setProvider(e.target.value)}
                >
                  {["OMDb", "TMDB", "Kinopoisk", "AniList"].map((p) => (
                    <option key={p} value={p}>
                      {p === "OMDb" ? "OMDB" : p}
                    </option>
                  ))}
                </select>
              </label>
              <label className="field">
                {t("Тип")}{" "}
                <select
                  value={kind}
                  onChange={(e) => setKind(e.target.value as "Movie" | "Tv")}
                >
                  <option value="Movie">{t("Фильм")} </option>
                  <option value="Tv">{t("Сериал")} </option>
                </select>
              </label>
            </div>
            <Button
              disabled={disabled || !query.trim()}
              onClick={() => void lookup()}
            >
              <Icon name="search" size={18} />
              {busy ? t("Поиск…") : t("Найти метаданные")}
            </Button>
            {choices?.length === 0 && (
              <p className="muted">{t("Совпадений не найдено.")} </p>
            )}
            {choices?.map((choice) => (
              <button
                className="metadata-choice"
                key={choice.handle}
                disabled={disabled}
                onClick={() =>
                  void run("metadata.select", {
                    hash: item.hash,
                    handle: choice.handle,
                  }).then((result) => {
                    if (result) {
                      setEditing(false);
                      actions.notify(t("Метаданные обновлены."));
                    }
                  })
                }
              >
                <Poster
                  metadata={choice.metadata}
                  title={choice.metadata.title}
                />
                <span>
                  <strong>{choice.metadata.title}</strong>
                  <small>
                    {choice.metadata.year} ·{" "}
                    {choice.metadata.provider === "OMDb"
                      ? "OMDB"
                      : choice.metadata.provider}
                  </small>
                </span>
                <Icon name="check" size={18} />
              </button>
            ))}
          </Panel>
          <Panel title={t("Автоматическое обновление")}>
            <p className="muted">
              {t(
                "Использует общий приоритет источников из настроек. Сброс удаляет только метаданные карточки.",
              )}{" "}
            </p>
            <div className="button-row">
              <Button
                disabled={disabled}
                onClick={() =>
                  void run<{ found: boolean }>("metadata.refresh", {
                    hash: item.hash,
                  }).then((result) => {
                    if (result)
                      actions.notify(
                        result.found
                          ? t("Метаданные обновлены.")
                          : t("Уверенное совпадение не найдено."),
                      );
                  })
                }
              >
                {t("Обновить")}{" "}
              </Button>
              <Button
                kind="danger"
                disabled={disabled}
                onClick={() =>
                  void actions
                    .confirm(
                      t("Сбросить метаданные?"),
                      t(
                        "Постер и описание будут удалены. Фильм и история просмотра сохранятся.",
                      ),
                    )
                    .then((ok) => {
                      if (ok)
                        return run("metadata.reset", {
                          hash: item.hash,
                          confirmed: true,
                        });
                    })
                }
              >
                {t("Сбросить")}{" "}
              </Button>
            </div>
          </Panel>
        </>
      )}
      {busy && (
        <div className="inline-loading">
          <span className="spinner" />
          {t("Выполняется операция…")}{" "}
        </div>
      )}
    </Sheet>
  );
}

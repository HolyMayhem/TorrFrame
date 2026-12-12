import { ReleaseSearchControls, defaultSearchSelection, type SearchSelection } from "../components/ReleaseSearchControls";
import { externalSearchNames } from "../components/ExternalSearchSettings";
import { t } from "../i18n";
import { Catalog } from "./Catalog";
import { useEffect, useState, useRef } from "react";
import { useAction, type Actions } from "../actions";
import type { TorrentResult, SearchPreset } from "../types";
import { Button, Empty, Icon, Poster, size } from "../components/Ui";

type SearchSourceState = { id?: string; name: string; phase: string; count: number; issue?: string | null };
type SearchResponse = {
  items: TorrentResult[];
  partial: boolean;
  viewId?: string;
  version?: number;
  total?: number;
  offset?: number;
  nextOffset?: number | null;
  searching?: boolean;
  facets?: Record<string, string[]>;
  hiddenByFilters?: number;
  hiddenByPolicy?: number;
  sources?: SearchSourceState[];
};

function translationLabel(code: string) {
  switch (code) {
    case "dub": return t("Дубляж", "Dubbed");
    case "multi": return t("Многоголосый перевод", "Multi-voice");
    case "dual": return t("Двухголосый перевод", "Two voices");
    case "single": return t("Одноголосый перевод", "Single voice");
    case "author": return t("Авторский перевод", "Named translator");
    default: return code;
  }
}
function sourceStatus({ phase, count, issue }: SearchSourceState) {
  switch (phase) {
    case "Unsupported": return t("Сервер не поддерживает этот поиск", "This server does not support this search");
    case "Waiting": return t("Ожидание", "Waiting");
    case "Searching": return t("Поиск…", "Searching…");
    case "Complete": return t(`Найдено ${count}`, `${count} found`);
    case "Empty": return t("Ничего не найдено", "No results");
    case "Partial":
      if (issue === "AccessRestricted") return t(`Найдено ${count}, доступ ограничен`, `${count} found, access restricted`);
      if (issue === "AuthenticationRequired") return t(`Найдено ${count}, нужен вход`, `${count} found, sign-in required`);
      return t(`Найдено ${count}, частично`, `${count} found, partial`);
    case "AuthenticationRequired": return t("Нужен вход", "Sign-in required");
    case "AccessRestricted": return t("Доступ ограничен", "Access restricted");
    case "InvalidResponse": return t("Ошибка ответа", "Invalid response");
    case "TimedOut": return t("Тайм-аут", "Timed out");
    default: return t("Недоступен", "Unavailable");
  }
}
export function Search({
  actions,
  preset,
  language,
  revision,
}: {
  actions: Actions;
  preset: SearchPreset;
  language: "ru" | "en";
  revision: number;
}) {
  const [mode, setMode] = useState<"titles" | "torrents">(
    preset.query ? "torrents" : "titles",
  );
  const [query, setQuery] = useState(preset.query);
  useEffect(() => {
    setQuery(preset.query);
    if (preset.query) setMode("torrents");
  }, [preset]);
  return (
    <>
      <div className="page-heading">
        <h1>{t("Поиск")}</h1>
        <p>
          {t(
            "Выбирайте из подборок, ищите фильмы и раздачи.",
            "Browse collections, find titles and torrents.",
          )}
        </p>
      </div>
      <div
        className="chips"
        role="group"
        aria-label={t("Где искать", "Search in")}
      >
        <button
          className={mode === "titles" ? "selected" : ""}
          aria-pressed={mode === "titles"}
          onClick={() => setMode("titles")}
        >
          {t("Фильмы и сериалы", "Movies and series")}
        </button>
        <button
          className={mode === "torrents" ? "selected" : ""}
          aria-pressed={mode === "torrents"}
          onClick={() => setMode("torrents")}
        >
          {t("Раздачи")}
        </button>
      </div>
      {mode === "titles" ? (
        <Catalog
          actions={actions}
          language={language}
          revision={revision}
          query={query}
          setQuery={setQuery}
        />
      ) : (
        <TorrentSearch
          actions={actions}
          preset={preset}
          query={query}
          setQuery={setQuery}
        />
      )}
    </>
  );
}

function TorrentSearch({
  actions,
  preset,
  query,
  setQuery,
}: {
  actions: Actions;
  preset: SearchPreset;
  query: string;
  setQuery: (query: string) => void;
}) {
  const [source, setSource] = useState("all"),
    [filter, setFilter] = useState(preset.filter || "Movies"),
    [snapshot, setSnapshot] = useState<SearchResponse | null>(null),
    [view, setView] = useState<SearchResponse | null>(null),
    [selection, setSelection] = useState<SearchSelection>(defaultSearchSelection),
    [added, setAdded] = useState<Record<string, string>>({}),
    [sort, setSort] = useState("seeds");
  const [loadingMore, setLoadingMore] = useState(false);
  const { run, busy, disabled } = useAction(actions);
  const jackettEnabled = actions.remote.state?.settings.jackettEnabled === true;
  const globalRussianPreference = actions.remote.state?.settings.torrentSearch.preferRussian ?? true;
  const preferRussian = selection.preferRussian ?? globalRussianPreference;
  const searchVersion = useRef(0);
  const activeSearch = useRef<AbortController | null>(null);
  useEffect(() => {
    searchVersion.current++;
    setSnapshot(null);
    setView(null);
    setSelection(defaultSearchSelection);
    if (!jackettEnabled && source === "jackett") {
      setSource("builtin");
      setFilter(current => current === "All" ? "Movies" : current);
    }
    return () => { searchVersion.current++; activeSearch.current?.abort(); };
  }, [source, jackettEnabled, filter, preset, query]);
  useEffect(() => {
    setFilter(preset.filter || "Movies");
    setSnapshot(null);
    setView(null);
  }, [preset]);
  const search = async () => {
    if (!query.trim() || (source === "jackett" && !jackettEnabled)) return;
    const version = ++searchVersion.current;
    const controller = new AbortController();
    activeSearch.current = controller;
    setSnapshot(null);
    setView(null);
    const accept = (data: SearchResponse) => {
      if (version !== searchVersion.current) return;
      setSnapshot(previous => data.version != null && previous?.viewId === data.viewId &&
        previous?.version === data.version ? previous : data);
    };
    const titleMatches = query.trim() === preset.query.trim();
    const response = await run<SearchResponse>(
      "search",
      {
        query: query.trim(),
        filter,
        source,
        originalTitle: titleMatches ? preset.originalTitle : undefined,
        year: titleMatches ? preset.year : undefined,
        tmdbId: titleMatches ? preset.tmdbId : undefined,
      },
      accept,
      controller.signal,
    );
    if (activeSearch.current === controller) activeSearch.current = null;
    if (response) accept(response);
  };
  const cancel = () => {
    searchVersion.current++;
    activeSearch.current?.abort();
    activeSearch.current = null;
    setSnapshot(current => current ? { ...current, searching: false } : current);
  };
  const isDefault = selection.sort === "Recommended" && preferRussian === globalRussianPreference && !selection.minBytes && !selection.maxBytes &&
    !selection.minSeeds && Object.values(selection.facets).every(values => values.length === 0);
  const remoteCommand = actions.remote.command;
  const notify = useRef(actions.notify);
  notify.current = actions.notify;
  useEffect(() => {
    if (!snapshot?.viewId || isDefault) { setView(null); return; }
    let live = true;
    const timer = setTimeout(() => {
      void remoteCommand<SearchResponse>("search.view", { viewId: snapshot.viewId, ...selection, preferRussian })
        .then(response => { if (live) setView(response); })
        .catch(error => { if (live) notify.current(error instanceof Error ? error.message : t("Операция не выполнена.")); });
    }, 140);
    return () => { live = false; clearTimeout(timer); };
  }, [snapshot, selection, isDefault, preferRussian, remoteCommand]);
  const add = async (result: TorrentResult) => {
    const response = await run<{ hash: string }>("library.add", {
      handle: result.handle,
    });
    if (response) {
      setAdded((a) => ({ ...a, [result.handle]: response.hash }));
      actions.notify(t("Фильм добавлен в медиатеку."));
      actions.openItem(response.hash);
    }
  };
  const summary = !isDefault && view?.viewId === snapshot?.viewId ? view ?? snapshot : snapshot;
  const [appended, setAppended] = useState<{ base: SearchResponse; page: SearchResponse } | null>(null);
  const expanded = appended?.base === summary ? appended?.page : undefined;
  const pagingContext = useRef({ summary, selection });
  pagingContext.current = { summary, selection };
  async function loadMore() {
    const current = expanded ?? summary;
    if (loadingMore || !summary || !current?.viewId || current.nextOffset == null) return;
    setLoadingMore(true);
    try {
      const next = await remoteCommand<SearchResponse>("search.view", {
        viewId: current.viewId, ...selection, preferRussian, offset: current.nextOffset, version: current.version,
      });
      if (pagingContext.current.summary !== summary || pagingContext.current.selection !== selection) return;
      const items = next.offset === current.nextOffset && next.version === current.version
        ? [...current.items, ...next.items] : next.items;
      setAppended({ base: summary, page: { ...next, items } });
    } catch (error) {
      notify.current(error instanceof Error ? error.message : t("Операция не выполнена."));
    } finally { setLoadingMore(false); }
  }
  const results = expanded?.items ?? summary?.items ?? null;
  const sorted = summary?.viewId ? results : results &&
    [...results].sort((a, b) => {
      const priority = preferRussian ? (b.russianRank ?? 0) - (a.russianRank ?? 0) : 0;
      return priority || (sort === "size" ? (b.size ?? -1) - (a.size ?? -1) : (b.seeds ?? -1) - (a.seeds ?? -1));
    });
  const hidden = summary?.hiddenByFilters ?? 0;
  const excluded = summary?.hiddenByPolicy ?? 0;
  const sources = snapshot?.sources ?? [];
  const sourceNames = Object.fromEntries(sources.map(item => [item.id ?? item.name, item.name]));
  return (
    <>
      <label className="field">
        {t("Источник", "Source")}
        <select
          value={source}
          onChange={(e) => {
            setSource(e.target.value);
            if (e.target.value === "builtin" && filter === "All")
              setFilter("Movies");
          }}
        >
          <option value="all">{t("Все активные источники", "All active sources")}</option>
          <option value="builtin">TorrentSearch</option>
          {Object.entries(actions.remote.state?.settings.externalSearch ?? {}).filter(([id, value]) => id !== "jackett" && value.enabled)
            .map(([id]) => <option value={id} key={id}>{externalSearchNames[id] ?? id}</option>)}
          {jackettEnabled && <option value="jackett">Jackett</option>}
        </select>
      </label>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void search();
        }}
        className="search-form"
      >
        <label className="search-input">
          <Icon name="search" />
          <input
            autoComplete="off"
            enterKeyHint="search"
            placeholder={t("Фильм, сериал или релиз")}
            aria-label={t("Название для поиска")}
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
        </label>
        <Button
          type="submit"
          kind="primary"
          disabled={disabled || !query.trim()}
        >
          {busy ? t("Поиск…") : t("Найти")}
        </Button>
        {busy && activeSearch.current && <Button onClick={cancel} type="button">{t("Отменить", "Cancel")}</Button>}
      </form>
      <div className="chips">
        {[
          ...(source === "jackett" ? [["All", t("Все")]] : []),
          ["Movies", t("Фильмы")],
          ["TV Shows", t("Сериалы")],
        ].map(([value, label]) => (
          <button
            key={value}
            className={filter === value ? "selected" : ""}
            onClick={() => setFilter(value)}
          >
            {label}
          </button>
        ))}
      </div>
      {sources.length > 0 && (
        <div className="chips muted" aria-label={t("Статусы источников", "Source statuses")}>
          {sources.map((item) => <span key={item.id ?? item.name}>{item.name} · {sourceStatus(item)}</span>)}
        </div>
      )}
      {snapshot?.viewId && <ReleaseSearchControls available={snapshot.facets ?? {}} names={sourceNames}
        selection={selection} total={summary?.total ?? 0} preferRussian={preferRussian} onChange={setSelection} />}
      {excluded > 0 && <p className="muted">{t(
        `Исключено настройками TorrentSearch: ${excluded}`, `Excluded by TorrentSearch settings: ${excluded}`
      )}</p>}
      {hidden > 0 && sorted && sorted.length > 0 && (
        <p className="muted">{t(`Скрыто фильтрами: ${hidden}`, `Hidden by filters: ${hidden}`)}</p>
      )}
      {source === "jackett" &&
      !actions.remote.state?.settings.jackettKeyConfigured ? (
        <Empty icon="search" title={t("Подключите Jackett")}>
          {t(
            "Укажите адрес и API-ключ в настройках приложения. Они общие для TV и телефона.",
          )}{" "}
        </Empty>
      ) : busy && !results ? (
        <div className="loading">
          <span className="spinner" />
          {t("Ищем на ваших трекерах…")}{" "}
        </div>
      ) : sorted === null ? (
        <Empty icon="search" title={t("Какой фильм посмотрим?")}>
          {t("Введите название. Раздачи появятся после поиска.")}{" "}
        </Empty>
      ) : sorted.length === 0 && snapshot?.searching ? (
        <div className="loading"><span className="spinner" />{t("Ищем на ваших трекерах…")}</div>
      ) : sorted.length === 0 ? (
        <Empty icon="search" title={hidden > 0
          ? t(`Скрыто фильтрами: ${hidden}`, `Hidden by filters: ${hidden}`)
          : summary?.partial ? t("Поиск не завершился", "Search was incomplete") : t("Ничего не найдено")}>
          {hidden > 0 ? t("Сбросьте фильтры текущего поиска.", "Reset the filters for this search.")
            : excluded > 0 ? t("Измените настройки TorrentSearch и повторите поиск.", "Change the TorrentSearch settings and search again.")
            : summary?.partial ? t("Проверьте статусы источников.", "Check the source statuses.")
            : t("Попробуйте другое название или измените категорию.")}
        </Empty>
      ) : (
        <>
          {!snapshot?.viewId && <div className="results-heading">
            <span>
              {sorted.length}
              {t("раздач")}{" "}
            </span>
            <select
              aria-label={t("Сортировка результатов")}
              value={sort}
              onChange={(e) => setSort(e.target.value)}
            >
              <option value="seeds">{t("Больше сидов")} </option>
              <option value="size">{t("По размеру")} </option>
            </select>
          </div>}
          {summary?.partial && (
            <p className="notice">
              {t("Некоторые индексаторы вернули неполные результаты.")}{" "}
            </p>
          )}
          <div className="torrent-list">
            {sorted.map((result) => (
              <article className="torrent" key={result.handle}>
                {result.metadata && (
                  <Poster metadata={result.metadata} title={result.title} />
                )}
                <div className="torrent-content">
                  <strong>{result.metadata?.title || result.title}</strong>
                  <p>{result.title}</p>
                  {(result.quality || result.release?.studios.length || result.release?.audioLanguages.length) ? (
                    <p className="muted">{[result.quality, result.release?.audioLanguages.join(" / ").toUpperCase(),
                      result.release?.studios.join(" / ")].filter(Boolean).join(" · ")}</p>
                  ) : null}
                  {result.release && (result.release.details || result.release.translations?.length || result.release.seasons.length || result.release.subtitleLanguages.length) ? (
                    <details>
                      <summary>{t("Подробнее", "Details")}</summary>
                      <p>{[
                        result.release.seasons.length ? t("Сезоны", "Seasons") + " " + result.release.seasons.join(", ") : "",
                        result.release.episodes.length ? t("Серии", "Episodes") + " " + result.release.episodes.join(", ") : "",
                        result.release.details,
                        result.release.translations?.map(translationLabel).join(" / "),
                        result.release.subtitleLanguages.length ? t("Субтитры", "Subtitles") + " " + result.release.subtitleLanguages.join(" / ").toUpperCase() : "",
                      ].filter(Boolean).join(" · ")}</p>
                    </details>
                  ) : null}
                  <div className="torrent-stats">
                    <span className="seed">↑ {result.seeds ?? "—"}</span>
                    <span>{result.size == null ? "—" : size(result.size)}</span>
                    <span>{result.sourceNames?.join(" · ") || result.tracker}</span>
                    {result.peers != null && <span>↓ {result.peers}</span>}
                  </div>
                  <Button
                    disabled={disabled || !!added[result.handle]}
                    onClick={() => void add(result)}
                  >
                    <Icon
                      name={added[result.handle] ? "check" : "plus"}
                      size={16}
                    />
                    {added[result.handle] ? t("В медиатеке") : t("Добавить")}
                  </Button>
                </div>
              </article>
            ))}
          </div>
          {!snapshot?.searching && (expanded ?? summary)?.nextOffset != null && <div className="button-row">
            <Button disabled={loadingMore} onClick={() => void loadMore()}>{loadingMore
              ? t("Загрузка…", "Loading…") : t("Показать ещё", "Show more")}</Button>
          </div>}
        </>
      )}
    </>
  );
}

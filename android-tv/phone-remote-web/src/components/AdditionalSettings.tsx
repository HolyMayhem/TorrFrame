import { useEffect, useState } from "react";
import type { Actions } from "../actions";
import type { Settings, SearchOptions, PlayerPreferences, PerformanceSettings } from "../types";
import { Panel, Toggle, Button } from "./Ui";
import { t } from "../i18n";

export function RussianReleasePriority({ checked, onChange }: {
  checked: boolean;
  onChange: (value: boolean) => void;
}) {
  return (
    <>
      <Toggle label={t("Русские раздачи выше", "Russian releases first")} checked={checked} onChange={onChange} />
      <p className="muted">{t(
        "Действует в TorrentSearch и Jackett. Сначала раздачи с указанной русской озвучкой, затем с русскими субтитрами.",
        "Applies to TorrentSearch and Jackett. Russian audio comes first, then Russian subtitles when indicated.",
      )}</p>
    </>
  );
}

export function AdditionalSettings({
  category,
  draft,
  edit,
  actions,
  providers,
}: {
  category: "appearance" | "player" | "playback" | "searchGeneral" | "searchBuiltin" | "performance";
  draft: Settings;
  edit: (key: string, value: unknown) => void;
  actions: Actions;
  providers: { id: string; name: string }[];
}) {
  const [players, setPlayers] = useState<
    { component: string; label: string }[]
  >([]);
  useEffect(() => {
    if (category !== "player" || !actions.remote.connected) return;
    let active = true;
    void actions.remote
      .command<{ items: typeof players }>("settings.players")
      .then((result) => {
        if (active) setPlayers(result.items);
      })
      .catch(() => {});
    return () => {
      active = false;
    };
  }, [actions.remote.connected, actions.remote.command, category]);
  const p = draft.builtInPlayer,
    s = draft.torrentSearch;
  const player = (key: keyof PlayerPreferences, value: unknown) =>
    edit("builtInPlayer", { ...p, [key]: value });
  const search = (key: keyof SearchOptions, value: unknown) =>
    edit("torrentSearch", { ...s, [key]: value });
  function select(
    label: string,
    value: string | number,
    values: [string | number, string, boolean?][],
    change: (value: string) => void,
  ) {
    return (
      <label className="field">
        {label}
        <select value={value} onChange={(e) => change(e.target.value)}>
          {values.map(([key, title, disabled]) => (
            <option key={key} value={key} disabled={disabled}>
              {title}
            </option>
          ))}
        </select>
      </label>
    );
  }
  function multi(
    label: string,
    key: "resolutions" | "formats",
    values: string[],
  ) {
    return (
      <div>
        <p>{label}</p>
        <div className="chips">
          {values.map((value) => (
            <label className="check-label" key={value}>
              <input
                type="checkbox"
                checked={s[key].includes(value)}
                onChange={(e) =>
                  search(
                    key,
                    e.target.checked
                      ? [...s[key], value]
                      : s[key].filter((item) => item !== value),
                  )
                }
              />
              {value}
            </label>
          ))}
        </div>
      </div>
    );
  }
  return (
    <>
      {category === "appearance" && <Panel title={t("Оформление", "Appearance")}>
        <div className="field-grid">
          {select(
            t("Тема", "Theme"),
            draft.uiTheme,
            [
              ["dark", t("Тёмная", "Dark")],
              ["light", t("Светлая", "Light")],
              ["amoled", "AMOLED"],
            ],
            (value) => edit("uiTheme", value),
          )}
          {select(
            t("Акцент", "Accent"),
            draft.uiAccent,
            [
              ["green", t("Зелёный", "Green")],
              ["white", t("Белый", "White")],
              ["orange", t("Оранжевый", "Orange")],
              ["pink", t("Розовый", "Pink")],
              ["blue", t("Синий", "Blue")],
            ],
            (value) => edit("uiAccent", value),
          )}
          {select(
            t("Масштаб интерфейса", "Interface scale"),
            draft.uiScalePercent,
            [70, 75, 80, 85, 90, 95, 100, 105, 110].map((v) => [v, `${v}%`]),
            (value) => edit("uiScalePercent", Number(value)),
          )}
        </div>
        <Button disabled={draft.uiScalePercent === 85} onClick={() => edit("uiScalePercent", 85)}>
          {t("Сбросить масштаб", "Reset interface scale")}
        </Button>
      </Panel>}
      {category === "appearance" && <Panel title={t("Язык и управление", "Language and controls")}>
        {select(t("Язык интерфейса", "Interface language"), draft.uiLanguage,
          [["ru", "Русский"], ["en", "English"]], value => edit("uiLanguage", value))}
        <Toggle
          label={t("Звуки интерфейса", "Interface sounds")}
          checked={draft.uiSoundsEnabled}
          onChange={(value) => edit("uiSoundsEnabled", value)}
        />
        <Toggle
          label={t("Подсказки навигации", "Navigation hints")}
          checked={draft.showNavigationHints}
          onChange={(value) => edit("showNavigationHints", value)}
        />
      </Panel>}
      {category === "appearance" && <Panel title={t("Анимации и эффекты", "Animations and effects")}>
        {(() => {
          const preferences = draft.performance;
          const custom = preferences?.profile === "Custom";
          const enabled = draft.animationsEnabled && (!custom || preferences.motion !== "Off");
          const effects: [string, string][] = [
            ["Off", t("Выключены", "Off")], ["Reduced", t("Упрощённые", "Reduced")], ["Full", t("Полные", "Full")],
          ];
          return <>
            <Toggle label={t("Анимации интерфейса", "Interface animations")} checked={enabled} onChange={(value) => {
              edit("animationsEnabled", value);
              if (value && preferences?.motion === "Off") edit("performance", { ...preferences, motion: "Full" });
            }} />
            {custom ? <>
              {enabled && select(t("Интенсивность анимаций", "Animation intensity"), preferences.motion, effects.slice(1),
                (motion) => edit("performance", { ...preferences, motion }))}
              {select(t("Визуальные эффекты", "Visual effects"), preferences.effects, effects,
                (value) => edit("performance", { ...preferences, effects: value }))}
            </> : <p className="muted">{t("Интенсивность и эффекты задаёт профиль производительности.", "The performance profile sets animation intensity and effects.")}</p>}
          </>;
        })()}
      </Panel>}
      {category === "player" && <Panel title={t("Плеер", "Player")}>
        {select(
          t("Режим воспроизведения", "Playback mode"),
          draft.playerMode,
          [
            ["Internal", t("Встроенный", "Built-in")],
              ["External", t("Внешний", "External"), !players.some(({ component }) => component === draft.externalPlayer)],
            ["Ask", t("Спрашивать", "Ask each time")],
          ],
          (value) => edit("playerMode", value),
        )}
        <label className="field">
          {t("Внешний плеер", "External player")}
          <select
            value={draft.externalPlayer}
            onChange={(e) => {
              const component = e.target.value;
              edit("externalPlayer", component);
              if (component) edit("playerMode", "External");
              else if (draft.playerMode === "External") edit("playerMode", "Internal");
            }}
          >
            <option value="">{t("Не выбран", "Not selected")}</option>
            {draft.externalPlayer &&
              !players.some((p) => p.component === draft.externalPlayer) && (
                <option value={draft.externalPlayer}>
                  {t("Недоступен", "Unavailable")}
                </option>
              )}
            {players.map((p) => (
              <option key={p.component} value={p.component}>
                {p.label}
              </option>
            ))}
          </select>
        </label>
      </Panel>}
      {category === "playback" && <Panel title={t("Встроенный плеер", "Built-in player")}>
        <div className="field-grid">
          {select(
            t("Скорость", "Speed"),
            p.speed,
            [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2].map((v) => [v, `${v}×`]),
            (value) => player("speed", Number(value)),
          )}
          {select(
            t("Изображение", "Video aspect"),
            p.aspect,
            [
              ["Fit", t("Вместить", "Fit")],
              ["Zoom", t("Увеличить", "Zoom")],
              ["Fill", t("Растянуть", "Fill")],
            ],
            (value) => player("aspect", value),
          )}
          {select(
            t("Декодер аудио", "Audio decoder"),
            p.decoder,
            [
              ["Device", t("Устройство", "Device")],
              ["Ffmpeg", "FFmpeg"],
            ],
            (value) => player("decoder", value),
          )}
          {select(
            t("Размер субтитров", "Subtitle size"),
            p.subtitleSize,
            [75, 100, 125, 150, 175].map((v) => [v, `${v}%`]),
            (value) => player("subtitleSize", Number(value)),
          )}
          {select(t("Отступ субтитров снизу", "Subtitle bottom margin"), p.subtitleMargin ?? 4,
            [2, 4, 6, 8, 10, 12, 16, 20].map(v => [v, `${v}%`]), value => player("subtitleMargin", Number(value)))}
          {select(
            t("Цвет субтитров", "Subtitle color"),
            p.subtitleColor,
            [
              ["White", t("Белый", "White")],
              ["Yellow", t("Жёлтый", "Yellow")],
            ],
            (value) => player("subtitleColor", value),
          )}
        </div>
        <p className="muted">
          {t(
            "Смена декодера применяется при следующем запуске плеера.",
            "Decoder changes apply the next time the player starts.",
          )}
        </p>
        <Toggle
          label={t("Подстройка частоты кадров", "Match frame rate")}
          checked={p.matchFrameRate}
          onChange={(value) => player("matchFrameRate", value)}
        />
        <Toggle
          label={t("Пропускать тишину", "Skip silence")}
          checked={p.skipSilence}
          onChange={(value) => player("skipSilence", value)}
        />
        <Toggle
          label={t("Фон субтитров", "Subtitle background")}
          checked={p.subtitleBackground}
          onChange={(value) => player("subtitleBackground", value)}
        />
        <Toggle
          label={t("Жирные субтитры", "Bold subtitles")}
          checked={p.subtitleBold}
          onChange={(value) => player("subtitleBold", value)}
        />
        <Toggle
          label={t("Встроенный стиль субтитров", "Embedded subtitle styles")}
          checked={p.embeddedSubtitleStyle}
          onChange={(value) => player("embeddedSubtitleStyle", value)}
        />
      </Panel>}
      {category === "performance" && draft.performance && <Panel title={t("Производительность", "Performance")}>
        {(() => {
          const preferences = draft.performance;
          const change = <K extends keyof PerformanceSettings,>(key: K, value: PerformanceSettings[K]) =>
            edit("performance", { ...preferences, [key]: value });
          const sizes = (current: number, values: number[]): [string, string][] => [...new Set([...values, current])]
            .sort((a, b) => a - b).map((value) => [String(value), `${value} ${t("МБ", "MB")}`]);
          return <>
            {select(t("Профиль производительности", "Performance profile"), preferences.profile, [
              ["Automatic", t("Автоматический", "Automatic")], ["Economy", t("Экономичный", "Economy")],
              ["Balanced", t("Сбалансированный", "Balanced")], ["Maximum", t("Максимальный", "Maximum")],
              ["Custom", t("Пользовательский", "Custom")],
            ], (value) => {
              change("profile", value);
              if (value === "Maximum") edit("animationsEnabled", true);
            })}
            {preferences.profile === "Custom" && <>
              {select(t("Кеш встроенного TorrServer", "Local TorrServer cache"), String(preferences.torrentCacheMb),
                sizes(preferences.torrentCacheMb, [16, 32, 48, 64, 96, 128, 256, 512]), (value) => change("torrentCacheMb", Number(value)))}
              {select(t("Кеш изображений в памяти", "Image cache in memory"), String(preferences.imageCacheMb),
                sizes(preferences.imageCacheMb, [8, 12, 16, 24, 32, 48, 64, 96]), (value) => change("imageCacheMb", Number(value)))}
              <Toggle label={t("Предзагрузка страниц поиска", "Preload search results")} checked={preferences.preload}
                onChange={(value) => change("preload", value)} />
              {select(t("Частота фоновых проверок", "Background check frequency"), preferences.background, [
                ["Low", t("Редко", "Low")], ["Normal", t("Обычно", "Normal")], ["High", t("Часто", "High")],
              ], (value) => change("background", value))}
            </>}
            <p className="muted">{t("Профиль задаёт размер кеша встроенного сервера при запуске. Настройки движка меняют кеш выбранного TorrServer.", "The profile sets the built-in server cache at startup. Engine settings change the cache on the selected TorrServer.")}</p>
          </>;
        })()}
      </Panel>}
      {category === "searchBuiltin" && <Panel title={t("Источники", "Sources")}>
        <div className="button-row">
          <Button onClick={() => search("sources", null)}>
            {t("Все источники", "All sources")}
          </Button>
          <Button onClick={() => search("sources", [])}>
            {t("Ни одного", "None")}
          </Button>
        </div>
        <div className="chips">
          {providers.map((provider) => (
            <label className="check-label" key={provider.id}>
              <input
                type="checkbox"
                checked={s.sources == null || s.sources.includes(provider.id)}
                onChange={(e) => {
                  const sources = s.sources ?? providers.map((p) => p.id);
                  search(
                    "sources",
                    e.target.checked
                      ? [...sources, provider.id]
                      : sources.filter((id) => id !== provider.id),
                  );
                }}
              />
              {provider.name}
            </label>
          ))}
        </div>
          <label className="field">
            {t("Ожидание источника, сек", "Source timeout, seconds")}
            <input
              type="number"
              min={5}
              max={60}
              value={s.timeout / 1000}
              onChange={(e) => search("timeout", Number(e.target.value) * 1000)}
            />
          </label>
        <Button onClick={() => edit("torrentSearch", { ...s, sources: null, timeout: 18000 })}>
          {t("Сбросить настройки источников", "Restore source defaults")}
        </Button>
      </Panel>}
      {category === "searchGeneral" && <Panel title={t("Фильтры и порядок раздач", "Filters and result order")}>
        <RussianReleasePriority checked={s.preferRussian ?? true} onChange={(value) => search("preferRussian", value)} />
        {multi(t("Разрешение", "Resolution"), "resolutions", [
          "480p",
          "720p",
          "1080p",
          "2160p",
        ])}
        {multi(t("Формат раздачи", "Release format"), "formats", [
          "WEB-DL",
          "WEBRip",
          "BluRay",
          "BDRip",
          "HDTV",
          "DVD",
        ])}
        <p className="muted">
          {t(
            "Без выбранных значений — любое разрешение или формат.",
            "No selection allows any resolution or format.",
          )}
        </p>
        <div className="field-grid">
          <label className="field">
            {t("Минимальный размер, ГиБ", "Minimum size, GiB")}
            <input
              type="number"
              min={0}
              max={1024}
              step={0.5}
              value={s.minBytes / 1073741824}
              onChange={(e) =>
                search(
                  "minBytes",
                  Math.round(Number(e.target.value) * 1073741824),
                )
              }
            />
          </label>
          <label className="field">
            {t(
              "Максимальный размер, ГиБ (0 — без ограничения)",
              "Maximum size, GiB (0 — unlimited)",
            )}
            <input
              type="number"
              min={0}
              max={1024}
              step={0.5}
              value={s.maxBytes / 1073741824}
              onChange={(e) =>
                search(
                  "maxBytes",
                  Math.round(Number(e.target.value) * 1073741824),
                )
              }
            />
          </label>
          <label className="field">
            {t("Минимум сидов", "Minimum seeds")}
            <input
              type="number"
              min={0}
              max={10000}
              value={s.minSeeds}
              onChange={(e) => search("minSeeds", Number(e.target.value))}
            />
          </label>
          {select(
            t("Название для поиска", "Search title"),
            s.titleMode,
            [
              ["Original", t("Оригинальное", "Original")],
              ["Russian", t("Русское", "Russian")],
              ["Both", t("Оба", "Both")],
            ],
            (value) => search("titleMode", value),
          )}
          {select(t("Предпочтительные языки поиска", "Preferred search languages"),
            [...(s.preferredTitleLanguages || [])].sort().join(","),
            [["", t("Автоматически", "Automatic")], ["ru", t("Русский", "Russian")],
              ["en", t("Английский", "English")], ["en,ru", t("Русский и английский", "Russian and English")]],
            (value) => search("preferredTitleLanguages", value ? value.split(",") : []))}

        </div>
        <Toggle
          label={t(
            "Скрывать раздачи с 0 сидов",
            "Hide torrents with zero seeds",
          )}
          checked={s.hideZero}
          onChange={(value) => search("hideZero", value)}
        />
        <Button
          onClick={() =>
            edit("torrentSearch", {
              sources: s.sources,
              resolutions: [],
              formats: [],
              minBytes: 0,
              maxBytes: 0,
              minSeeds: 0,
              hideZero: false,
              timeout: s.timeout,
              titleMode: "Both",
              preferRussian: true,
              preferredTitleLanguages: [],
            })
          }
        >
          {t(
            "Сбросить общие настройки поиска",
            "Restore general search defaults",
          )}
        </Button>
      </Panel>}
    </>
  );
}

import { ExternalSearchSettings, externalSearchNames, searchSourceStatusLabel } from "../components/ExternalSearchSettings";
import { AdditionalSettings } from "../components/AdditionalSettings";
import { CatalogNetworkSettings } from "../components/CatalogNetworkSettings";
import { t, webLanguage, setWebLanguage } from "../i18n";
import { useEffect, useState, type ReactNode } from "react";
import { request } from "../api";
import { useAction, type Actions } from "../actions";
import type { Engine, Settings, Snapshot } from "../types";
import { Button, Icon, Panel, CollapsiblePanel, Sheet, Toggle } from "../components/Ui";
type Category = "phone" | "server" | "search" | "catalog" | "metadata" |
  "playback" | "updates" | "app" | "about";

const appSections = ["appearance", "performance"] as const;
const searchSections = ["searchGeneral", "searchBuiltin", ...Object.keys(externalSearchNames)];
function sectionTitle(id: string) {
  switch (id) {
    case "appearance": return t("Оформление", "Appearance");
    case "performance": return t("Производительность", "Performance");
    case "searchGeneral": return t("Общие настройки поиска", "General search settings");
    case "searchBuiltin": return t("Встроенный TorrentSearch", "Built-in TorrentSearch");
    default: return externalSearchNames[id];
  }
}

export function SettingsPage({ state, actions }: { state: Snapshot; actions: Actions }) {
  const [category, setCategory] = useState<Category>("app");
  const categories: [Category, string][] = [
    ["phone", "Phone Remote"],
    ["server", "TorrServer"],
    ["search", t("Поиск", "Search")],
    ["catalog", t("Каталог", "Catalog")],
    ["metadata", t("Метаданные", "Metadata")],
    ["playback", t("Воспроизведение", "Playback")],
    ["updates", t("Обновления", "Updates")],
    ["app", t("Приложение", "App")],
    ["about", t("О приложении", "About")],
  ];
  const [section, setSection] = useState<string | null>(null);
  function openCategory(value: Category) {
    setSection(null);
    setCategory(value);
  }
  const title = (section && sectionTitle(section)) || categories.find(([id]) => id === category)?.[1];
  return (
    <>
      <div className="page-heading settings-heading">
        <h1>{t("Настройки")}</h1>
        <p>{state.device.name}</p>
      </div>
      <div className="settings-layout">
        <label className="field settings-select">
          {t("Категория", "Category")}
          <select value={category} onChange={(event) => openCategory(event.target.value as Category)}>
            {categories.map(([id, name]) => <option key={id} value={id}>{name}</option>)}
          </select>
        </label>
        <nav className="settings-categories" aria-label={t("Категории настроек", "Settings categories")}>
          {categories.map(([id, name]) => (
            <button key={id} type="button" aria-current={id === category ? "true" : undefined}
              onClick={() => openCategory(id)}>
              <span>{name}</span><Icon name="chevron" size={16} />
            </button>
          ))}
        </nav>
        <section className="settings-content" aria-labelledby="settings-category-title">
          <h2 id="settings-category-title">{title}</h2>
          <AppSettings state={state} actions={actions} category={category} section={section} setSection={setSection}>
            <div hidden={category !== "server"}>
              <ServerSettings state={state} actions={actions} />
            </div>
            {category === "about" && <AboutSettings state={state} actions={actions} />}
          </AppSettings>
        </section>
      </div>
    </>
  );
}
function AppSettings({ state, actions, category, section, setSection, children }: {
  state: Snapshot;
  actions: Actions;
  category: Category;
  section: string | null;
  setSection: (value: string | null) => void;
  children: ReactNode;
}) {
  const [original, setOriginal] = useState<Settings | null>(null);
  const [edits, setEdits] = useState<Record<string, unknown>>({});
  const [sourceStatuses, setSourceStatuses] = useState<Record<string, string>>({});
  const sourceEdit = (field: string, value: unknown) => {
    if (section) setSourceStatuses(previous => ({ ...previous, [section]: "" }));
    edit(field, value);
  };
  const { run, busy, disabled } = useAction(actions);
  const base = original ?? state.settings;
  const externalEdits = edits.externalSearch as Partial<Settings["externalSearch"]> | undefined;
  const externalSearch = Object.fromEntries(Object.entries(base.externalSearch ?? {}).map(([id, source]) =>
    [id, { ...source, ...externalEdits?.[id] }]));
  const draft = { ...base, ...edits, externalSearch } as Settings;
  const configuredSources = state.settings.torrentSearch.sources;
  const activeBuiltin = state.searchProviders.filter(provider => configuredSources?.includes(provider.id) ?? true).length;
  const changed = original !== null;
  const conflict = changed && base.revision !== state.settings.revision;
  const markDraft = actions.remote.setDraftDirty;
  useEffect(() => {
    markDraft("app-settings", changed);
    return () => markDraft("app-settings", false);
  }, [changed, markDraft]);
  function edit(name: string, value: unknown) {
    setOriginal((previous) => previous ?? state.settings);
    setEdits((previous) => ({ ...previous, [name]: value }));
  }
  function discard() {
    setEdits({});
    setOriginal(null);
  }
  const save = async () => {
    const changes = { ...edits };
    if (edits.catalogNetwork) {
      const { cubTokenConfigured: _, imageMirrors, ...network } = draft.catalogNetwork;
      changes.catalogNetwork = { ...network, imageMirrors: imageMirrors.filter(Boolean) };
    }
    const result = await run("settings.update", { revision: base.revision, edits: changes });
    if (result) {
      discard();
      actions.notify(t("Настройки сохранены в TorrFrame.", "Settings saved in TorrFrame."));
    }
  };
  const move = (index: number, direction: number) => {
    const order = [...draft.metadataOrder];
    [order[index], order[index + direction]] = [
      order[index + direction],
      order[index],
    ];
    edit("metadataOrder", order);
  };
  return (
    <>
      {conflict && !busy && (
        <div className="notice" role="status">
          <p>{t("Настройки изменились на другом устройстве.", "Settings changed on another device.")}</p>
          <Button onClick={discard}>{t("Загрузить актуальные")}</Button>
        </div>
      )}
      <fieldset className="settings-fields" disabled={busy} hidden={category === "server" || category === "about"}>
        {category === "phone" && <>
        <Panel title={t("Язык Phone Remote", "Phone Remote language")}>
          <label className="field">
            {t("Язык Phone Remote", "Phone Remote language")}
            <select value={webLanguage()} onChange={event => setWebLanguage(event.target.value as "ru" | "en")}>
              <option value="ru">Русский</option><option value="en">English</option>
            </select>
          </label>
        </Panel>
        <Panel title={t("Текущая сессия", "Current session")}>
          <p className="muted">
            {location.host}<br />TorrFrame {state.device.appVersion}
            {t(
              ". Доступ действует 7 дней. Его можно отозвать в настройках телевизора. HTTP в локальной сети не шифрует трафик.",
            )}{" "}
          </p>
          <p className="muted">{t("QR-код, порт и список устройств доступны в Phone Remote на Android.",
            "The QR code, port and paired devices are available in Phone Remote on Android.")}</p>
          <Button
            kind="danger"
            disabled={!actions.remote.connected}
            onClick={() =>
              void actions
                .confirm(
                  t("Завершить эту сессию?"),
                  t("Для нового подключения откройте Phone Remote в TorrFrame."),
                )
                .then(async (ok) => {
                  if (ok) {
                    await request("/api/logout", {}, state.csrf);
                    location.reload();
                  }
                })
            }
          >
            {t("Отключить этот браузер")}{" "}
          </Button>
        </Panel>
        </>}
        {(category === "app" || category === "search") && !section &&
          <div className="settings-categories settings-subsections">
            {(category === "app" ? appSections : searchSections).map(id => {
              const source = state.settings.externalSearch?.[id];
              const builtinStatus = id === "searchBuiltin" && t(
                `Активные источники · ${activeBuiltin} из ${state.searchProviders.length}`,
                `Enabled sources · ${activeBuiltin} of ${state.searchProviders.length}`);
              const status = builtinStatus || source && [
                source.enabled ? t("Включён", "Enabled") : t("Выключен", "Disabled"),
                source.configured ? t("Настроен", "Configured") : t("Не настроен", "Not configured"),
                searchSourceStatusLabel(sourceStatuses[id]),
              ].filter(Boolean).join(" · ");
              return <button type="button" key={id} onClick={() => setSection(id)}>
                <span>{sectionTitle(id)}{status && <small className="muted">{status}</small>}</span>
                <Icon name="chevron" size={16} />
              </button>;
            })}
          </div>}
        {section && <div className="button-row">
          <Button onClick={() => setSection(null)}>{category === "search" ?
            t("К настройкам поиска", "Back to search settings") : t("К настройкам приложения", "Back to app settings")}</Button>
        </div>}
        {category === "search" && section && section in externalSearchNames &&
          <ExternalSearchSettings draft={draft} base={base} actions={actions} changed={changed} disabled={disabled}
            edit={sourceEdit} selected={section} status={sourceStatuses[section]}
            setStatus={status => setSourceStatuses(previous => ({ ...previous, [section]: status }))} />}
        {category === "metadata" && <Panel title={t("Источники метаданных")}>
          <p className="muted">
            {t(
              "Первый уверенный результат завершает поиск.", "The first confident match ends the search.",
            )}{" "}
          </p>
          <div className="priority">
            {draft.metadataOrder.map((provider, index) => (
              <div key={provider}>
                <span className="priority-number">{index + 1}</span>
                <strong>
                  {provider === "OMDb"
                    ? "OMDB"
                    : provider === "Kinopoisk"
                      ? t("Кинопоиск")
                      : provider}
                </strong>
                <button
                  aria-label={t("Поднять {v0}", { v0: provider })}
                  disabled={index === 0}
                  onClick={() => move(index, -1)}
                >
                  ↑
                </button>
                <button
                  aria-label={t("Опустить {v0}", { v0: provider })}
                  disabled={index === draft.metadataOrder.length - 1}
                  onClick={() => move(index, 1)}
                >
                  ↓
                </button>
              </div>
            ))}
          </div>
          <Toggle
            label={t("AniList для аниме")}
            checked={draft.aniListEnabled}
            onChange={(value) => edit("aniListEnabled", value)}
          />
          <label className="field">
            {t("Язык метаданных")}{" "}
            <select
              value={draft.language}
              onChange={(e) => edit("language", e.target.value)}
            >
              <option value="ru-RU">{t("Русский")} </option>
              <option value="en-US">{t("Английский")} </option>
            </select>
          </label>
          <Button
            kind="danger"
            disabled={disabled}
            onClick={() =>
              void actions
                .confirm(
                  t("Очистить кеш метаданных?"),
                  t("Сохранённые карточки фильмов остаются в медиатеке."),
                )
                .then((ok) => {
                  if (ok)
                    return run("settings.clearMetadataCache", {
                      confirmed: true,
                    });
                })
            }
          >
            {t("Очистить кеш метаданных")}{" "}
          </Button>
        </Panel>}
        {category === "playback" && <Panel title={t("Продолжение просмотра и языки", "Resume and languages")}>
          <Toggle
            label={t("Продолжать просмотр")}
            checked={draft.resume}
            onChange={(value) => edit("resume", value)}
          />
          <div className="field-grid">
            <label className="field">
              {t("Язык аудио")}{" "}
              <input
                value={draft.audioLanguage}
                placeholder="ru / en"
                maxLength={40}
                onChange={(e) => edit("audioLanguage", e.target.value)}
              />
            </label>
            <label className="field">
              {t("Язык субтитров")}{" "}
              <input
                value={draft.subtitleLanguage}
                placeholder="ru / en"
                maxLength={40}
                onChange={(e) => edit("subtitleLanguage", e.target.value)}
              />
            </label>
          </div>
        </Panel>}
        {category === "catalog" && <CatalogNetworkSettings value={draft.catalogNetwork} edit={edit} />}
        {(category === "playback" || section === "appearance" || section === "performance" ||
          section === "searchGeneral" || section === "searchBuiltin") && (
          <AdditionalSettings
            category={section === "appearance" || section === "performance" || section === "searchGeneral" ||
              section === "searchBuiltin" ? section : "playback"}
            draft={draft}
            edit={edit}
            actions={actions}
            providers={state.searchProviders}
          />
        )}
        {category === "updates" && <>
        <Panel title={t("Обновления приложения")}>
          <p>TorrFrame {state.device.appVersion}</p>
          {state.updates.lastCheck > 0 && <p className="muted">
            {t("Последняя проверка", "Last checked")} {new Date(state.updates.lastCheck).toLocaleString()}
          </p>}
          <label><input type="checkbox" checked={state.updates.autoCheck} onChange={(e) =>
            void run("updates.preferences", { autoCheck: e.target.checked, autoDownload: state.updates.autoDownload })} />
            {t("Автоматически проверять обновления", "Automatically check for updates")}
          </label>
          <label><input type="checkbox" checked={state.updates.autoDownload} onChange={(e) =>
            void run("updates.preferences", { autoCheck: state.updates.autoCheck, autoDownload: e.target.checked })} />
            {t("Автоматически скачивать обновления", "Automatically download updates")}
          </label>
          {state.updates.availableVersion && <p>
            {state.updates.releaseTitle || state.updates.availableVersion}
            {state.updates.releaseDate && " · " + state.updates.releaseDate.slice(0, 10)}
            {state.updates.assetSize > 0 && " · " + updateSize(state.updates.assetSize)}
          </p>}
          {state.updates.releaseNotes && <details>
            <summary>{t("Список изменений", "Release notes")}</summary>
            <p style={{ whiteSpace: "pre-wrap", overflowWrap: "anywhere" }}>{state.updates.releaseNotes}</p>
          </details>}
          <p className="muted">{t("Android может запросить подтверждение на устройстве с TorrFrame.", "Android may ask for confirmation on the device running TorrFrame.")}</p>
          <div className="button-row">
            <Button
              disabled={disabled || state.updates.installing || state.updates.busy || changed}
              onClick={() => void run("updates.check")}
            >
              {t("Проверить обновления")}{" "}
            </Button>
            {state.updates.availableVersion && !state.updates.downloaded && (
              <Button
                disabled={disabled || state.updates.installing || state.updates.busy}
                onClick={() => void run("updates.download")}
              >
                {t("Скачать")} {state.updates.availableVersion}
              </Button>
            )}
            {state.updates.progress && <Button disabled={disabled} onClick={() => void run("updates.cancel")}>
              {t("Отменить загрузку", "Cancel download")}
            </Button>}
            {state.updates.availableVersion && (
              <Button
                disabled={disabled || state.updates.installing || state.updates.busy}
                onClick={() =>
                  void actions
                    .confirm(
                      t("Обновить TorrFrame?", "Update TorrFrame?"),
                      t(
                        "Воспроизведение может прерваться. Если Android запросит подтверждение, ответьте на устройстве с TorrFrame.",
                        "Playback may be interrupted. If Android asks for confirmation, respond on the device running TorrFrame.",
                      ),
                    )
                    .then((ok) => {
                      if (ok) return run("updates.install", { confirmed: true });
                    })
                }
              >
                {t("Обновить TorrFrame", "Update TorrFrame")}{" "}
              </Button>
            )}
          </div>
          <p className="muted">
            {state.updates.progress
              ? updateProgress(state.updates.progress, t("с", "s"))
              : state.updates.busy
                ? t("Выполняется проверка или загрузка…", "Checking for or downloading the update…")
                : state.updates.message}
          </p>
        </Panel>
        <Panel title={t("Обновление TorrServer")}>
          <p>{t("Встроенный TorrServer", "Built-in TorrServer")} MatriX.146.1</p>
          <p className="muted">
            {t(
              "Встроенный бинарник обновляется вместе с APK. Обновление внешнего сервера выполняет его владелец.",
            )}{" "}
          </p>
          <Button
            disabled={disabled || state.updates.installing || state.updates.busy}
            onClick={() => void run("updates.server")}
          >
            {t("Проверить последнюю версию")}{" "}
          </Button>
          <p className="muted">
            {state.updates.serverVersion || t("Проверка ещё не выполнялась.")}
          </p>
        </Panel>
        </>}
      </fieldset>
      {children}
      {changed && <div className="sticky-save">
        <Button disabled={busy} onClick={discard}>{t("Отменить правки", "Discard changes")}</Button>
        <Button
          kind="save-settings"
          disabled={disabled || conflict}
          onClick={() => void save()}
        >
          <Icon name="check" size={18} />
          {busy ? t("Сохранение…") : t("Сохранить настройки")}
        </Button>
      </div>}
    </>
  );
}
type PrivacyPreview = { report: object; sections?: { title: string; lines: string[] }[] };

function AboutSettings({ state, actions }: { state: Snapshot; actions: Actions }) {
  const { run, disabled } = useAction(actions);
  const [report, setReport] = useState<PrivacyPreview | null>(null);
  const [documents, setDocuments] = useState<string[] | null>(null);
  const [license, setLicense] = useState({ name: "", content: "" });
  const consent = state.telemetryConsent;
  async function openLicenses() {
    const result = await run<{ documents: string[] }>("settings.licenses");
    if (result) setDocuments(result.documents);
  }
  async function selectLicense(name: string) {
    const result = await run<{ content: string }>("settings.licenses", { name });
    if (result) setLicense({ name, content: result.content });
  }
  return (
    <>
      <Panel title={`TorrFrame ${state.device.appVersion}`}>
        {state.device.buildDate && <p className="muted">{t("Дата сборки", "Build date")} {state.device.buildDate}</p>}
        <p className="muted">TorrServer by YouROK · Android · Media3</p>
        <p className="muted">This product uses the TMDB API but is not endorsed or certified by TMDB.</p>
        <div className="button-row">
          <Button disabled={disabled} onClick={() => void openLicenses()}>{t("Лицензии", "Licenses")}</Button>
          <a className="button" href="https://pay.cloudtips.ru/p/8b994ba5" target="_blank" rel="noopener noreferrer">
            {t("Поддержать TorrFrame", "Support TorrFrame")}
          </a>
          <a className="button" href="https://t.me/holymayhem" target="_blank" rel="noopener noreferrer">
            {t("Обратная связь", "Contact the developer")}
          </a>
        </div>
        <p className="muted">{t("Мастер первоначальной настройки доступен в приложении Android.",
          "The setup wizard is available in the Android app.")}</p>
      </Panel>
      {consent && <Panel title={t("Конфиденциальность", "Privacy")}>
        <p className="muted">{t(
          "Статистика помогает понять, на каких устройствах TorrFrame работает и какие функции используются. Отправка начинается только после вашего согласия.",
          "Statistics help us understand which devices run TorrFrame and which features are used. Sharing starts only after you opt in.",
        )}</p>
        <Toggle label={t("Статистика использования", "Usage statistics")}
          checked={consent === "Enabled"} disabled={disabled || consent === "Loading"}
          onChange={(enabled) => void run("privacy.choose", { enabled })} />
        <div className="button-row">
          <Button disabled={disabled} onClick={() => void run<PrivacyPreview>("privacy.preview", { language: webLanguage() })
            .then((result) => { if (result) setReport(result); })}>
            {t("Какие данные отправляются", "What gets shared")}
          </Button>
          <Button disabled={disabled || consent !== "Enabled"} onClick={() => void actions.confirm(
            t("Сбросить идентификатор статистики?", "Reset statistics ID?"),
            t("Локальная статистика очистится, а приложение получит новый идентификатор. Уже отправленные данные сохранятся до окончания срока хранения.",
              "Local statistics will be cleared and the app will receive a new ID. Previously shared data stays until its retention period ends."),
          ).then((confirmed) => { if (confirmed) return run("privacy.reset", { confirmed }); })}>
            {t("Сбросить идентификатор статистики", "Reset statistics ID")}
          </Button>
        </div>
      </Panel>}
      {report && <Sheet title={t("Конфиденциальность и статистика", "Privacy and statistics")} close={() => setReport(null)}>
        {report.sections?.map(section => <section key={section.title} className="privacy-section">
          <h3>{section.title}</h3>
          {section.lines.map(line => <p className="muted" key={line}>{line}</p>)}
        </section>)}
        <details>
          <summary>{t("Технические данные", "Technical data")}</summary>
          <pre className="settings-document">{JSON.stringify(report.report, null, 2)}</pre>
        </details>
      </Sheet>}
      {documents && <Sheet title={t("Лицензии", "Licenses")} close={() => setDocuments(null)}>
        <label className="field">{t("Документ", "Document")}
          <select value={license.name} disabled={disabled} onChange={(e) => void selectLicense(e.target.value)}>
            <option value="" disabled>{t("Выберите лицензию", "Choose a license")}</option>
            {documents.map((name) => <option key={name}>{name}</option>)}
          </select>
        </label>
        {license.content && <pre className="settings-document">{license.content}</pre>}
      </Sheet>}
    </>
  );
}
function ServerSettings({
  state,
  actions,
}: {
  state: Snapshot;
  actions: Actions;
}) {
  const [local, setLocal] = useState(state.settings.useLocalServer),
    [address, setAddress] = useState(state.settings.torrServerUrl),
    [port, setPort] = useState(String(state.settings.port)),
    [engine, setEngine] = useState<Engine | null>(null),
    [edits, setEdits] = useState<Record<string, string>>({}),
    [diagnosis, setDiagnosis] = useState<{
      latencyMs: number;
      speedMbps: number | null;
      failure: number | null;
    } | null>(null);
  const { run, busy, disabled } = useAction(actions);
  useEffect(() => {
    setLocal(state.settings.useLocalServer);
    setAddress(state.settings.torrServerUrl);
    setPort(String(state.settings.port));
    setEngine(null);
    setEdits({});
  }, [
    state.settings.useLocalServer,
    state.settings.torrServerUrl,
    state.settings.port,
  ]);
  const changed = local !== state.settings.useLocalServer || address !== state.settings.torrServerUrl
    || port !== String(state.settings.port) || Object.keys(edits).length > 0;
  const markDraft = actions.remote.setDraftDirty;
  useEffect(() => {
    markDraft("server-settings", changed);
    return () => markDraft("server-settings", false);
  }, [changed, markDraft]);
  const connect = async () => {
    const result = await run<{ message: string }>("server.connect", {
      revision: state.settings.revision,
      local,
      address,
      port: Number(port),
    });
    if (result) {
      actions.notify(result.message);
      await actions.remote.refresh();
    }
  };
  const load = async () => {
    const result = await run<Engine>("engine.get");
    if (result) {
      setEngine(result);
      setEdits({});
    }
  };
  const save = async () => {
    if (
      await actions.confirm(
        t("Применить параметры движка?"),
        t(
          "TorrServer пересоздаст Torrent-движок и сбросит активные раздачи, в том числе у других клиентов.",
        ),
      )
    ) {
      const result = await run<{ message: string }>("engine.save", {
        address: engine!.address,
        edits,
        base: Object.fromEntries(
          engine!.fields
            .filter((field) => field.key in edits)
            .map((field) => [field.key, field.value]),
        ),
        confirmed: true,
      });
      if (result) {
        actions.notify(result.message);
        await load();
      }
    }
  };
  const reset = async () => {
    if (
      await actions.confirm(
        t("Восстановить параметры сервера?"),
        t(
          "Сбрасываются все параметры движка, включая не показанные на экране. Активные раздачи будут сброшены.",
        ),
      )
    ) {
      const result = await run<{ message: string }>("engine.reset", {
        address: engine!.address,
        confirmed: true,
      });
      if (result) {
        actions.notify(result.message);
        await load();
      }
    }
  };
  return (
    <>
      <CollapsiblePanel openByDefault title={t("Подключение")}>
        <div className="server-status">
          <i
            className={`dot ${state.server.connection === "Connected" ? "live" : ""}`}
          />
          <strong>
            {
              {
                Connected: t("Подключено"),
                Connecting: t("Подключение…"),
                Unavailable: t("Сервер недоступен"),
                Error: t("Ошибка соединения"),
              }[state.server.connection]
            }
          </strong>
          <small>{state.server.version}</small>
        </div>
        <Toggle
          label={t("Использовать встроенный сервер")}
          checked={local}
          onChange={setLocal}
        />
        {local ? (
          <label className="field">
            {t("Порт встроенного сервера")}{" "}
            <input
              inputMode="numeric"
              type="number"
              min="1024"
              max="65535"
              value={port}
              onChange={(e) => setPort(e.target.value)}
            />
          </label>
        ) : (
          <label className="field">
            {t("Адрес TorrServer")}{" "}
            <input
              type="url"
              value={address}
              onChange={(e) => setAddress(e.target.value)}
              autoCapitalize="none"
              spellCheck={false}
            />
          </label>
        )}
        <div className="button-row">
          <Button disabled={disabled || state.playback.active} kind="primary" onClick={() => void connect()}>
            {t("Сохранить подключение")}
          </Button>
          <Button disabled={disabled} onClick={() => {
            setLocal(true);
            setAddress("http://localhost:8090");
            setPort("8090");
          }}>{t("Адрес по умолчанию", "Default address")}</Button>
        </div>
        <p className="muted">
          {t(
            "HTTP / HTTPS. При смене адреса медиатека сохраняется. Нужные раздачи должны существовать на выбранном сервере.",
          )}{" "}
        </p>
      </CollapsiblePanel>
      {state.server.local && (
        <CollapsiblePanel title={t("Встроенный TorrServer")}>
          <p>
            {state.server.process === "Running"
              ? t("Сервер запущен")
              : state.server.process === "Starting"
                ? t("Сервер запускается…")
                : state.server.process === "Stopping"
                  ? t("Сервер останавливается…")
                  : state.server.process === "Error"
                    ? t("Ошибка запуска")
                    : t("Сервер остановлен")}
          </p>
          {state.server.error && <p className="notice">{state.server.error}</p>}
          <div className="button-row">
            <Button
              disabled={disabled}
              onClick={() => void run("server.start")}
            >
              {t("Запустить")}{" "}
            </Button>
            <Button
              disabled={disabled || state.playback.active}
              onClick={() =>
                void actions
                  .confirm(
                    t("Перезапустить TorrServer?"),
                    t("Активные соединения и раздачи будут прерваны."),
                  )
                  .then((ok) => {
                    if (ok) return run("server.restart", { confirmed: true });
                  })
              }
            >
              {t("Перезапустить")}{" "}
            </Button>
            <Button
              kind="danger"
              disabled={disabled || state.playback.active}
              onClick={() =>
                void actions
                  .confirm(
                    t("Остановить TorrServer?"),
                    t("Сервер останется остановленным до нового запуска."),
                  )
                  .then((ok) => {
                    if (ok) return run("server.stop", { confirmed: true });
                  })
              }
            >
              {t("Остановить")}{" "}
            </Button>
          </div>
          <Toggle
            label={t("Запускать при загрузке TV")}
            checked={state.settings.startOnBoot}
            disabled={disabled}
            onChange={(enabled) =>
              void run("server.boot", {
                enabled,
                revision: state.settings.revision,
              })
            }
          />
        </CollapsiblePanel>
      )}
      {state.server.local && (
        <CollapsiblePanel title={t("Локальная сеть", "Local network")}>
          <Toggle
            label={t(
              "Доступ к TorrServer по сети",
              "Allow LAN access to TorrServer",
            )}
            checked={state.settings.lanAccess}
            disabled={disabled || state.playback.active}
            onChange={(enabled) => {
              void actions
                .confirm(
                  t("Изменить доступ по сети?", "Change LAN access?"),
                  t(
                    "TorrServer будет перезапущен.",
                    "TorrServer will restart.",
                  ),
                )
                .then((ok) => {
                  if (ok)
                    return run("server.lan", {
                      enabled,
                      revision: state.settings.revision,
                      confirmed: true,
                    });
                });
            }}
          />
        </CollapsiblePanel>
      )}
      <CollapsiblePanel title={t("Диагностика соединения")}>
        <p className="muted">
          {t(
            "Реальная загрузка 8 МиБ с сервера. На localhost измеряется соединение внутри приставки.",
          )}{" "}
        </p>
        <div className="button-row">
          <Button disabled={disabled} onClick={() => void run("server.check")}>
            {t("Проверить доступность")}{" "}
          </Button>
          <Button
            disabled={disabled}
            onClick={() =>
              void run<typeof diagnosis>("server.diagnose").then((result) => {
                if (result) setDiagnosis(result);
              })
            }
          >
            {t("Тест скорости")}{" "}
          </Button>
        </div>
        {diagnosis && (
          <div className="metrics">
            <div>
              <strong>
                {diagnosis.latencyMs.toFixed(1)} <small>{t("мс")} </small>
              </strong>
              <span>{t("время ответа")} </span>
            </div>
            <div>
              <strong>
                {diagnosis.speedMbps !== null
                  ? diagnosis.speedMbps.toFixed(2)
                  : "—"}{" "}
                <small>{diagnosis.speedMbps !== null ? t("Мбит/с") : ""}</small>
              </strong>
              <span>
                {diagnosis.speedMbps !== null
                  ? t("средняя скорость HTTP")
                  : t("скорость не измерена")}
              </span>
            </div>
          </div>
        )}
      </CollapsiblePanel>
      <CollapsiblePanel title={t("Параметры Torrent-движка")}>
        <p className="muted">
          {t(
            "Показаны только поля, предоставленные вашим сервером. Сохранение пересоздаёт движок и сбрасывает активные раздачи.",
          )}{" "}
        </p>
        <Button disabled={disabled} onClick={() => void load()}>
          <Icon name="refresh" size={18} />
          {engine ? t("Загрузить актуальные") : t("Загрузить с сервера")}
        </Button>
        {engine && (
          <>
            <div className="engine-fields">
              {engine.fields.map((field) =>
                field.boolean ? (
                  <Toggle
                    key={field.key}
                    label={
                      webLanguage() === "en" ? field.labelEn : field.labelRu
                    }
                    checked={(edits[field.key] ?? field.value) === "true"}
                    onChange={(value) =>
                      setEdits((prev) => ({
                        ...prev,
                        [field.key]: String(value),
                      }))
                    }
                  />
                ) : (
                  <label className="field" key={field.key}>
                    {webLanguage() === "en" ? field.labelEn : field.labelRu}
                    <input
                      type="number"
                      inputMode="decimal"
                      step={field.key === "CacheSize" ? "any" : 1}
                      min={field.min}
                      max={field.max}
                      value={edits[field.key] ?? field.value}
                      onChange={(e) =>
                        setEdits((prev) => ({
                          ...prev,
                          [field.key]: e.target.value,
                        }))
                      }
                    />
                    <small>
                      {webLanguage() === "en" ? field.hintEn : field.hintRu}
                    </small>
                  </label>
                ),
              )}
            </div>
            <div className="button-row">
              <Button
                kind="primary"
                disabled={
                  disabled ||
                  state.playback.active ||
                  Object.keys(edits).length === 0
                }
                onClick={() => void save()}
              >
                {t("Сохранить на сервере")}{" "}
              </Button>
              {engine.canReset && (
                <Button
                  kind="danger"
                  disabled={disabled || state.playback.active}
                  onClick={() => void reset()}
                >
                  {t("Восстановить значения")}{" "}
                </Button>
              )}
            </div>
          </>
        )}
      </CollapsiblePanel>
      {busy && (
        <div className="inline-loading">
          <span className="spinner" />
          {t("Выполняется операция…")}{" "}
        </div>
      )}
    </>
  );
}

function updateSize(bytes: number) {
  return `${(bytes / (1024 * 1024)).toLocaleString(undefined, { maximumFractionDigits: 2 })} MiB`;
}

function updateProgress({ bytes, total, bytesPerSecond }: { bytes: number; total: number; bytesPerSecond: number }, second: string) {
  const size = updateSize(bytes);
  const progress = total > 0 ? `${Math.floor(bytes * 100 / total)}% · ${size} / ${updateSize(total)}` : size;
  return `${progress} · ${updateSize(bytesPerSecond)}/${second}`;
}

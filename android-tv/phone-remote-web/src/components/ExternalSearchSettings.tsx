import { t } from "../i18n";
import type { Actions } from "../actions";
import type { Settings, ExternalSearchSource } from "../types";
import { Button, Panel, Toggle } from "./Ui";

export const externalSearchNames: Record<string, string> = {
  jackett: "Jackett",
  prowlarr: "Prowlarr",
  jacred: "JacRed",
  torrserver: "TorrServer Search",
  torznab: "TorrServer Torznab",
};

export function searchSourceStatusLabel(status?: string) {
  switch (status) {
    case "Complete": return t("Подключение установлено", "Connected");
    case "Unsupported": return t("Сервер не поддерживает этот поиск", "This server does not support this search");
    case "Searching": return t("Проверка…", "Checking…");
    case undefined:
    case "": return "";
    default: return t("Не удалось подключиться", "Could not connect");
  }
}

export function ExternalSearchSettings({ draft, base, actions, changed, disabled, edit, selected, status, setStatus }: {
  draft: Settings; base: Settings; actions: Actions; changed: boolean; disabled: boolean;
  edit: (field: string, value: unknown) => void;
  selected: string;
  status?: string;
  setStatus: (value: string) => void;
}) {
  const current = draft.externalSearch?.[selected];
  const saved = base.externalSearch?.[selected];
  const server = selected === "torrserver" || selected === "torznab";
  function change(field: keyof ExternalSearchSource, value: boolean | string | number) {
    // Send only dirty fields. Key placeholders never clear stored credentials.
    const all = Object.fromEntries(Object.entries(draft.externalSearch ?? {}).flatMap(([id, source]) => {
      const differences = Object.fromEntries(Object.entries(source).filter(([key, old]) =>
        old !== base.externalSearch?.[id]?.[key as keyof ExternalSearchSource] &&
        key !== "keyConfigured" && key !== "backupKeyConfigured" && key !== "configured"));
      return Object.keys(differences).length ? [[id, differences]] : [];
    }));
    edit("externalSearch", { ...all, [selected]: { ...all[selected], [field]: value } });
  }
  async function check() {
    setStatus("Searching");
    const result = await actions.remote.command<{ status: string }>("settings.testSearchSource", { source: selected })
      .catch(() => ({ status: "Unavailable" }));
    setStatus(result.status);
  }

  return <Panel title={externalSearchNames[selected]}>
    <Toggle label={t("Включить источник", "Enable source")}
      checked={current?.enabled ?? saved?.enabled ?? false} onChange={value => change("enabled", value)} />
    {!server && <>
      <label className="field">{t("Адрес сервера", "Server address")}
        <input type="url" value={current?.url ?? saved?.url ?? ""} onChange={event => change("url", event.target.value)} />
      </label>
      <label className="field">{t("API-ключ", "API key")}
        <input type="password" autoComplete="new-password" value={current?.key ?? ""} onChange={event => change("key", event.target.value)}
          placeholder={saved?.keyConfigured ? t("Ключ сохранён", "Key saved") : ""} />
      </label>
      {saved?.keyConfigured && <Button onClick={() => change("key", "")}>{t("Удалить API-ключ", "Remove API key")}</Button>}
    </>}
    <label className="field">{t("Резервный адрес", "Backup address")}
      <input type="url" value={current?.backupUrl ?? saved?.backupUrl ?? ""} onChange={event => change("backupUrl", event.target.value)} />
    </label>
    {!server && <label className="field">{t("Ключ резервного сервера", "Backup server key")}
      <input type="password" autoComplete="new-password" value={current?.backupKey ?? ""}
        placeholder={saved?.backupKeyConfigured ? t("Ключ сохранён", "Key saved") : ""} onChange={event => change("backupKey", event.target.value)} />
    </label>}
    {!server && saved?.backupKeyConfigured && <Button onClick={() => change("backupKey", "")}>{t("Удалить резервный ключ", "Remove backup key")}</Button>}
    <label className="field">{t("Тайм-аут, с", "Timeout, s")}
      <input type="number" min={5} max={60} value={(current?.timeoutMs ?? saved?.timeoutMs ?? 18000) / 1000}
        onChange={event => change("timeoutMs", Number(event.target.value) * 1000)} />
    </label>
    <Button disabled={disabled || changed || !saved?.enabled || !saved.configured || status === "Searching"} onClick={() => void check()}>
      {t("Проверить подключение", "Test connection")}
    </Button>
    {status && <p className="muted" role="status">{searchSourceStatusLabel(status)}</p>}
  </Panel>;
}

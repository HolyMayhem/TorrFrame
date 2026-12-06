import { useState } from "react";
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

export function ExternalSearchSettings({ draft, base, actions, changed, disabled, edit }: {
  draft: Settings; base: Settings; actions: Actions; changed: boolean; disabled: boolean;
  edit: (field: string, value: unknown) => void;
}) {
  const [selected, setSelected] = useState("jackett");
  const [status, setStatus] = useState<Record<string, string>>({});
  const current = draft.externalSearch?.[selected];
  const saved = base.externalSearch?.[selected];
  const server = selected === "torrserver" || selected === "torznab";
  function change(field: keyof ExternalSearchSource, value: boolean | string | number) {
    // Send only dirty fields. Key placeholders never clear stored credentials.
    const all = Object.fromEntries(Object.entries(draft.externalSearch ?? {}).flatMap(([id, source]) => {
      const differences = Object.fromEntries(Object.entries(source).filter(([key, old]) =>
        old !== base.externalSearch?.[id]?.[key as keyof ExternalSearchSource] &&
        key !== "keyConfigured" && key !== "backupKeyConfigured"));
      return Object.keys(differences).length ? [[id, differences]] : [];
    }));
    edit("externalSearch", { ...all, [selected]: { ...all[selected], [field]: value } });
  }
  async function check() {
    const source = selected;
    setStatus(items => ({ ...items, [source]: "Searching" }));
    const result = await actions.remote.command<{ status: string }>("settings.testSearchSource", { source })
      .catch(() => ({ status: "Unavailable" }));
    setStatus(items => ({ ...items, [source]: result.status }));
  }

  return <Panel title={t("Источники поиска", "Search sources")}>
    <label className="field">{t("Источник", "Source")}
      <select value={selected} onChange={(event) => setSelected(event.target.value)}>
        {Object.entries(externalSearchNames).map(([id, name]) => <option key={id} value={id}>{name}</option>)}
      </select>
    </label>
    {selected !== "jackett" && <Toggle label={t("Включить источник", "Enable source")}
      checked={current?.enabled ?? saved?.enabled ?? false} onChange={value => change("enabled", value)} />}
    {!server && selected !== "jackett" && <>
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
    <Button disabled={disabled || changed || !saved?.enabled || status[selected] === "Searching"} onClick={() => void check()}>
      {t("Проверить подключение", "Test connection")}
    </Button>
    {status[selected] && <p className="muted" role="status">{
      status[selected] === "Complete" ? t("Подключение установлено", "Connected") :
      status[selected] === "Unsupported" ? t("Сервер не поддерживает этот поиск", "This server does not support this search") :
      status[selected] === "Searching" ? t("Проверка…", "Checking…") :
      t("Не удалось подключиться", "Could not connect")}</p>}
  </Panel>;
}

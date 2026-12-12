import { t } from "../i18n";
import { Button } from "./Ui";

export type SearchSelection = {
  facets: Record<string, string[]>;
  sort: string;
  preferRussian?: boolean;
  minBytes?: number;
  maxBytes?: number;
  minSeeds?: number;
};
export const defaultSearchSelection: SearchSelection = { facets: {}, sort: "Recommended" };

const gib = 1024 ** 3;
const basic = ["Resolution", "Audio", "Studio", "Season", "Source"];
const advanced = ["Format", "Color", "VideoCodec", "Subtitles"];

export function ReleaseSearchControls({ available, names, selection, total, preferRussian, onChange }: {
  available: Record<string, string[]>;
  names: Record<string, string>;
  selection: SearchSelection;
  total: number;
  preferRussian: boolean;
  onChange: (selection: SearchSelection) => void;
}) {
  const title: Record<string, string> = {
    Resolution: t("Разрешение", "Resolution"),
    Audio: t("Язык озвучки", "Audio language"),
    Studio: t("Студия озвучки", "Voice studio"),
    Season: t("Сезон", "Season"),
    Source: t("Источники", "Sources"),
    Format: t("Формат", "Format"),
    Color: "HDR / Dolby Vision",
    VideoCodec: t("Видеокодек", "Video codec"),
    Subtitles: t("Субтитры", "Subtitles"),
  };
  const labels = [
    ["Recommended", t("Рекомендуемые", "Recommended")],
    ["Seeds", t("Больше сидов", "Most seeds")],
    ["Peers", t("Больше пиров", "Most peers")],
    ["Resolution", t("Выше разрешение", "Highest resolution")],
    ["SizeSmall", t("Сначала маленькие", "Smallest first")],
    ["SizeLarge", t("Сначала большие", "Largest first")],
    ["Recent", t("Сначала новые", "Most recent")],
    ["Oldest", t("Сначала старые", "Oldest first")],
    ["Title", t("По названию", "Title")],
  ];
  const facet = (name: string) => {
    const chosen = selection.facets[name] ?? [];
    const choices = Array.from(new Set([...(available[name] ?? []), ...chosen]));
    if (!choices.length) return null;
    return <fieldset key={name}>
      <legend>{title[name]}</legend>
      <div className="chips">
        {choices.map((choice) => {
          const selected = chosen.includes(choice);
          const display = name === "Source" ? names[choice] || choice
            : name === "Audio" ? choice.toUpperCase()
            : name === "Subtitles" ? choice === "available" ? t("Есть", "Available") : t("Нет", "None")
            : choice;
          return <button key={choice} aria-pressed={selected} className={selected ? "selected" : ""} onClick={() => {
            const values = selected ? chosen.filter(value => value !== choice) : [...chosen, choice];
            onChange({ ...selection, facets: { ...selection.facets, [name]: values } });
          }}>{display}</button>;
        })}
      </div>
    </fieldset>;
  };
  const threshold = (name: "minBytes" | "maxBytes" | "minSeeds", label: string, values: number[], unit = 1) =>
    <label className="field">{label}
      <select value={selection[name] ?? ""} onChange={(event) => {
        const value = Number(event.currentTarget.value) || undefined;
        const updated = { ...selection, [name]: value };
        if (updated.minBytes && updated.maxBytes && updated.minBytes > updated.maxBytes) {
          if (name === "minBytes") updated.maxBytes = undefined;
          else updated.minBytes = undefined;
        }
        onChange(updated);
      }}>
        <option value="">{t("Любое", "Any")}</option>
        {values.map(value => <option value={value * unit} key={value}>{value}</option>)}
      </select>
    </label>;
  return <section className="release-controls">
    <div className="results-heading">
      <span>{t(`Найдено: ${total}`, `Results: ${total}`)}</span>
      <Button aria-pressed={preferRussian} kind={preferRussian ? "primary" : undefined}
        onClick={() => onChange({ ...selection, preferRussian: !preferRussian })}>
        {t("Русские выше", "Russian first")}
      </Button>
      <select aria-label={t("Сортировка", "Sort")} value={selection.sort} onChange={event => onChange({ ...selection, sort: event.target.value })}>
        {labels.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select>
    </div>
    <details>
      <summary>{t("Фильтры", "Filters")}</summary>
      <div className="release-filter-options">
        {basic.map(facet)}
        <details>
          <summary>{t("Дополнительные фильтры", "Advanced filters")}</summary>
          {advanced.map(facet)}
          <div className="field-grid">
            {threshold("minSeeds", t("Минимум сидов", "Minimum seeds"), [1, 5, 10, 20, 50, 100])}
            {threshold("minBytes", t("Минимальный размер, ГиБ", "Minimum size, GiB"), [1, 2, 4, 8, 16, 32], gib)}
            {threshold("maxBytes", t("Максимальный размер, ГиБ", "Maximum size, GiB"), [1, 2, 4, 8, 16, 32, 64], gib)}
          </div>
        </details>
        <Button onClick={() => onChange({ ...defaultSearchSelection, sort: selection.sort, preferRussian: selection.preferRussian })}>{t("Сбросить фильтры", "Reset filters")}</Button>
      </div>
    </details>
  </section>;
}

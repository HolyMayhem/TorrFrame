import { Fragment, useEffect, useRef, useState, type PointerEvent } from "react";
import { t } from "../i18n";

export function MetadataOrder({ order, onChange }: { order: string[]; onChange: (value: string[]) => void }) {
  const [picked, setPicked] = useState<string | null>(null);
  const [drag, setDrag] = useState<{ provider: string; distance: number } | null>(null);
  const strip = useRef<HTMLDivElement>(null);
  const active = useRef<{ id: number; x: number; index: number } | null>(null);
  const suppressClick = useRef(false);
  const pendingFocus = useRef<string | null>(null);
  const buttons = useRef(new Map<string, HTMLButtonElement>());

  useEffect(() => {
    if (pendingFocus.current) buttons.current.get(pendingFocus.current)?.focus({ preventScroll: true });
    pendingFocus.current = null;
  }, [order]);

  function move(index: number, destination: number, keepFocus: boolean) {
    if (destination < 0 || destination >= order.length || destination === index) return;
    const updated = [...order];
    const [provider] = updated.splice(index, 1);
    updated.splice(destination, 0, provider);
    if (keepFocus) pendingFocus.current = provider;
    onChange(updated);
  }

  function pointerDown(event: PointerEvent<HTMLButtonElement>, index: number) {
    if (!event.isPrimary || event.button !== 0) return;
    event.currentTarget.setPointerCapture(event.pointerId);
    suppressClick.current = false;
    active.current = { id: event.pointerId, x: event.clientX, index };
  }

  function pointerMove(event: PointerEvent<HTMLButtonElement>) {
    const gesture = active.current;
    if (gesture?.id !== event.pointerId) return;
    const distance = event.clientX - gesture.x;
    if (Math.abs(distance) < 6 && !suppressClick.current) return;
    const stride = ((strip.current?.clientWidth ?? 0) + 22) / order.length;
    suppressClick.current = true;
    setDrag({ provider: order[gesture.index], distance: Math.max(-gesture.index * stride,
      Math.min((order.length - 1 - gesture.index) * stride, distance)) });
  }

  function pointerEnd(event: PointerEvent<HTMLButtonElement>) {
    const gesture = active.current;
    if (gesture?.id !== event.pointerId) return;
    if (suppressClick.current) {
      const stride = ((strip.current?.clientWidth ?? 0) + 22) / order.length;
      const destination = Math.min(order.length - 1, Math.max(0, gesture.index + Math.round((event.clientX - gesture.x) / stride)));
      move(gesture.index, destination, false);
      setPicked(null);
    }
    active.current = null;
    setDrag(null);
  }

  return <>
    <div className="metadata-chain" ref={strip} role="group" aria-label={t("Порядок поиска", "Lookup order")}>
      {order.map((provider, index) => <Fragment key={provider}>
        {index > 0 && <span aria-hidden="true">→</span>}
        <button type="button" ref={element => { if (element) buttons.current.set(provider, element); else buttons.current.delete(provider); }}
          aria-pressed={picked === provider} data-dragging={drag?.provider === provider || undefined}
          style={drag?.provider === provider ? { transform: `translateX(${drag.distance}px)` } : undefined}
          onClick={event => {
            if (event.detail !== 0 && suppressClick.current) return;
            setPicked(current => current === provider ? null : provider);
          }}
          onPointerDown={event => pointerDown(event, index)}
          onPointerMove={pointerMove} onPointerUp={pointerEnd}
          onPointerCancel={() => { active.current = null; setDrag(null); }}
          onKeyDown={event => {
            if (event.key === "Escape" && picked) { setPicked(null); event.preventDefault(); return; }
            const delta = event.key === "ArrowLeft" ? -1 : event.key === "ArrowRight" ? 1 : 0;
            if (!delta) return;
            event.preventDefault();
            if (picked === provider) move(index, index + delta, true);
            else buttons.current.get(order[index + delta])?.focus();
          }}>
          {provider === "Kinopoisk" ? t("Кинопоиск", "Kinopoisk") : provider}
        </button>
      </Fragment>)}
    </div>
    <p className="muted">{picked
      ? t("Перемещайте источник стрелками влево и вправо. Нажмите Enter, чтобы закончить.",
        "Use the left and right arrows to move the source. Press Enter to finish.")
      : t("Первое уверенное совпадение завершает поиск. Перетащите источник, чтобы изменить порядок.",
        "The first confident match ends the search. Drag a source to reorder it.")}</p>
  </>;
}

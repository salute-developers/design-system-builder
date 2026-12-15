import { Visible } from '../../components/rendering';
import { useEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { MarkdownPreview } from './MarkdownPreview';

const clamp = (value: number) => Math.min(80, Math.max(20, value));

/** Разделитель использует ту же зону захвата9px и шаг8/16px, что панели редакторов токенов. */
export const DocumentPanes = ({
    mode,
    content,
    children,
}: {
    mode: 'editor' | 'preview' | 'split';
    content: string;
    children: ReactNode;
}) => {
    const host = useRef<HTMLDivElement>(null);
    const drag = useRef<{ pointerId: number; x: number; width: number; ratio: number }>();
    const [ratio, setRatio] = useState(50);
    useEffect(() => {
        drag.current = undefined;
    }, [mode]);
    return (
        <div
            ref={host}
            className={`document-panes document-panes-${mode}`}
            style={{ '--document-editor-width': `${ratio}%` } as CSSProperties}
        >
            <Visible when={mode !== 'preview'}>{children}</Visible>
            <Visible when={mode === 'split'}>
                <button
                    type="button"
                    className="document-pane-resizer"
                    role="separator"
                    aria-label="Ширина Markdown-редактора"
                    aria-orientation="vertical"
                    aria-valuemin={20}
                    aria-valuemax={80}
                    aria-valuenow={Math.round(ratio)}
                    aria-valuetext={`${Math.round(ratio)}%`}
                    onPointerDown={(event) => {
                        if (event.button !== 0) return;
                        event.preventDefault();
                        event.currentTarget.setPointerCapture?.(event.pointerId);
                        drag.current = {
                            pointerId: event.pointerId,
                            x: event.clientX,
                            ratio,
                            width: host.current!.clientWidth,
                        };
                    }}
                    onPointerMove={(event) => {
                        const start = drag.current;
                        if (!start || start.pointerId !== event.pointerId) return;
                        setRatio(clamp(start.ratio + ((event.clientX - start.x) * 100) / Math.max(1, start.width)));
                    }}
                    onPointerUp={() => {
                        drag.current = undefined;
                    }}
                    onPointerCancel={() => {
                        drag.current = undefined;
                    }}
                    onLostPointerCapture={() => {
                        drag.current = undefined;
                    }}
                    onKeyDown={(event) => {
                        const step = ((event.shiftKey ? 16 : 8) * 100) / Math.max(1, host.current!.clientWidth);
                        const values: Record<string, number> = {
                            ArrowLeft: ratio - step,
                            ArrowRight: ratio + step,
                            Home: 20,
                            End: 80,
                        };
                        const next = values[event.key];
                        if (next === undefined) return;
                        event.preventDefault();
                        setRatio(clamp(next));
                    }}
                />
            </Visible>
            <Visible when={mode !== 'editor'}>
                <div className="document-preview-pane" id="document-live-preview">
                    <MarkdownPreview content={content} />
                </div>
            </Visible>
        </div>
    );
};

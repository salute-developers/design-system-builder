import { useState } from 'react';
import { CopyOutline, DoneOutline } from '@salutejs/sdds-icons/16';
import styled from 'styled-components';
import { copyText } from '../../utils/copyText';

const Copy = styled.button`
    display: inline-flex;
    gap: 5px;
    align-items: center;
    border: 0;
    border-radius: 4px;
    background: transparent;
    color: inherit;
    padding: 3px 6px;
    font: inherit;
    cursor: pointer;
    &:hover, &:focus-visible { background: rgba(255,255,255,.12); }
`;
const Block = styled.div`
    min-width: 0;
    margin: 6px 0;
    background: #26282e;
    border-radius: 6px;
    overflow: hidden;
    header { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 5px 8px; font-size: 12px; }
    pre { overflow-x: auto; margin: 0; padding: 8px; white-space: pre; }
`;
function CopyButton({ value }: { value: string }) {
    const [status, setStatus] = useState<'idle' | 'copied' | 'failed'>('idle');
    const copy = async () => {
        try {
            await copyText(value);
            setStatus('copied');
        } catch {
            setStatus('failed');
        }
    };
    return <>
        <Copy type="button" aria-label="Скопировать код" title={status === 'copied' ? 'Скопировано' : 'Скопировать код'} onClick={copy} onBlur={() => setStatus('idle')}>
            {status === 'copied' ? <DoneOutline aria-hidden /> : <CopyOutline aria-hidden />}
            {status === 'copied' ? 'Скопировано' : 'Копировать'}
        </Copy>
        {status === 'failed' && <small role="alert">Не удалось скопировать. Выделите текст вручную.</small>}
    </>;
}

export function CodeSnippet({ language, code }: { language: string; code: string }) {
    return <Block>
        <header><span>{language || 'Код'}</span><CopyButton value={code} /></header>
        <pre aria-label={language || 'Код'}><code>{code}</code></pre>
    </Block>;
}

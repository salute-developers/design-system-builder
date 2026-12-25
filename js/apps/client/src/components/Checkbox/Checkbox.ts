import styled from 'styled-components';

const checkMark =
    "url(\"data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 12 12'%3E%3Cpath d='M2.5 6.2 5 8.5l4.5-5' fill='none' stroke='%23fff' stroke-width='1.6' stroke-linecap='round' stroke-linejoin='round'/%3E%3C/svg%3E\")";
const dash =
    "url(\"data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 12 12'%3E%3Cpath d='M3 6h6' stroke='%23fff' stroke-width='1.6' stroke-linecap='round'/%3E%3C/svg%3E\")";

/**
 * Флажок интерфейса конструктора: тёмный квадрат в цвет полей, отмеченный — акцентный с галочкой, частичный
 * (`indeterminate`) — с чертой. Нативный `input`, поэтому клавиатура, подписи и состояние для программ чтения экрана
 * работают без дополнительной разметки.
 */
export const Checkbox = styled.input.attrs({ type: 'checkbox' })`
    width: 16px;
    height: 16px;
    margin: 0;
    flex: none;
    appearance: none;
    border: 1px solid #4a5361;
    border-radius: 4px;
    background: #20252c center / 12px 12px no-repeat;
    cursor: pointer;

    &:checked,
    &:indeterminate {
        border-color: var(--p-accent, #2b8ced);
        background-color: var(--p-accent, #2b8ced);
    }
    &:checked {
        background-image: ${checkMark};
    }
    &:indeterminate {
        background-image: ${dash};
    }
    &:focus-visible {
        outline: 2px solid var(--p-accent, #2b8ced);
        outline-offset: 2px;
    }
    &:disabled {
        cursor: not-allowed;
        opacity: 0.5;
    }
`;

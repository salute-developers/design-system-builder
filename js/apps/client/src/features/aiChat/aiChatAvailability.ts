interface DraftView {
    /** `?versionId=` из адреса. */
    versionId?: string;
    /** `?version=` (semver) из адреса: граница чтения с versionId ещё может грузиться. */
    version?: string;
    /** Версия, которую фактически показывает редактор по границе чтения. */
    boundaryVersionId?: string;
    /** Режим загруженной темы; пока тема перезагружается, он неизвестен, и панель не прячем. */
    readOnly?: boolean;
}

/**
 * Агент пишет в черновик, поэтому чат доступен только в черновике, открытом на редактирование.
 * Опубликованную версию определяем и по `versionId`, и по semver в адресе, и по фактической границе чтения.
 */
export const isAiChatDraftView = ({ versionId, version, boundaryVersionId, readOnly }: DraftView) =>
    !versionId && !version && !boundaryVersionId && readOnly !== true;

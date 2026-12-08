import {
    component,
    mergeConfig,
    lineSkeletonConfig,
    textSkeleton,
    RectSkeleton,
    withSkeleton,
} from '@salutejs/plasma-new-hope/styled-components';

import { config as lineSkeletonCustomConfig } from './Skeleton.config';

// Обёртка Skeleton как в sdds-serv: конфиг темы ДС — у LineSkeleton, TextSkeleton строится поверх него.
const mergedLineSkeletonConfig = mergeConfig(lineSkeletonConfig, lineSkeletonCustomConfig);

export const LineSkeleton = component(mergedLineSkeletonConfig);

export const TextSkeleton = textSkeleton(LineSkeleton);

export { RectSkeleton, withSkeleton };

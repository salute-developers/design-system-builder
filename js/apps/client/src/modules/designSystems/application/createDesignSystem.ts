import type { CreateDesignSystemInput, DesignSystem } from '../domain/designSystem';

export type CreateDesignSystemRepository = {
    create: (projectId: string, input: CreateDesignSystemInput, key?: string) => Promise<DesignSystem>;
};

export const createDesignSystem = async (
    repository: CreateDesignSystemRepository,
    {
        projectId,
        key,
        ...input
    }: CreateDesignSystemInput & {
        projectId: string;
        key?: string;
    },
) => {
    const name = input.name.trim();
    if (!name) throw new Error('Введите название Design System.');
    return repository.create(projectId, { ...input, name, projectName: input.projectName || name }, key);
};

package com.dsbuilder.ai.chat.data.tools

import com.dsbuilder.ai.chat.application.ChatToolKind

/** Инструменты чтения DS. */
internal val designSystemTools = listOf(
    tool(
        "design_system_get_context",
        "Read the design system of this chat: name, description, active draft (draftId, draftRevision), " +
            "theme count and up to four theme previews (tenantId, name). All reads and writes target this " +
            "draft. Call it first when you need theme IDs or the current draft state.",
        "design-systems:read",
        ChatToolKind.READ,
    ),
    tool(
        "documentation_search",
        "Find integration instructions and examples in the latest published documentation of this design system " +
            "for a platform. Search for the component or for the requested setup topic. Follow a markdown hit's " +
            "kbUrl with documentation_fetch to read and cite the source. NOT_FOUND means no publication for " +
            "this platform. Do not retry with other queries.",
        "documentation:read",
        ChatToolKind.READ,
        text("platform", "Documentation platform, e.g. react, swiftui, compose or android-view."),
        flag(
            "singlePlatform",
            "True when this platform is the only requested documentation target and there are no other tasks. " +
                "NOT_FOUND then leads directly to the final answer. Omit for multi-platform requests.",
            required = false,
        ),
        text("query", "Component name or documentation topic."),
        integer("cursor", "Offset from nextCursor to continue this search.", required = false),
    ),
    tool(
        "documentation_fetch",
        "Read the source markdown and publication metadata of a documentation_search hit in this design system.",
        "documentation:read",
        ChatToolKind.READ,
        text("kbUrl", "Knowledge URL from a markdown search hit."),
    ),
)

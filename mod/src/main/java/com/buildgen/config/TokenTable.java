package com.buildgen.config;

import com.buildgen.style.MaterialSlot;
import java.util.Map;

/**
 * Lightweight token-lookup surface shared by component profiles, room
 * templates, cabinet profiles and room structures. {@code TokenStateResolver}
 * depends on this interface instead of requiring a full {@link ComponentProfile}.
 */
public interface TokenTable {
    String id();

    /** Template category used by state resolvers to decide furniture mirroring. */
    default ComponentProfile.TemplateKind templateKind() {
        return ComponentProfile.TemplateKind.COMPONENT;
    }

    /** Resolves one grid character through explicit tokens, built-in glyphs or '.' NONE. */
    ComponentProfile.TokenAction actionAt(char token);

    /** Shared single-character resolution helper for all profile types. */
    static ComponentProfile.TokenAction resolveAction(
            String ownerKind,
            String ownerId,
            char token,
            Map<Character, ComponentProfile.TokenAction> tokens,
            Map<ComponentProfile.GlyphFamily, MaterialSlot> glyphSlots) {
        ComponentProfile.TokenAction explicit = tokens.get(token);
        if (explicit != null) {
            return explicit;
        }
        ComponentProfile.TokenAction glyph = ComponentProfile.glyphAction(token, glyphSlots);
        if (glyph != null) {
            return glyph;
        }
        if (token == '.') {
            return ComponentProfile.TokenAction.none();
        }
        throw new ConfigException(ownerKind + " " + ownerId
                + " has no mapping for token '" + token + "'");
    }
}

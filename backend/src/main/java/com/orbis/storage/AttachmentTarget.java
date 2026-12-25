package com.orbis.storage;

import java.util.UUID;

/**
 * Implemented by the module that owns an attachable record. It decides who may see or change the
 * documents of a record, so the storage module needs no knowledge of other modules' rules.
 * Implementations throw 404 (record unknown or in another tenant) or 403 (not permitted).
 */
public interface AttachmentTarget {
    AttachmentOwner owner();

    void requireRead(UUID ownerId);

    void requireWrite(UUID ownerId);
}

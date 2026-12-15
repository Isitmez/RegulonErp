package com.regulon.suppliers;

import com.regulon.common.domain.ErrorCode;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import com.regulon.suppliers.domain.Supplier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Supplier master data: create, edit, read and list, with the input, duplicate and permission rules. */
class SupplierTest extends BackendTest {

    @Test
    void aSupplierIsCreatedEditedAndListed() {
        var created = backend.suppliers().create(admin, "ege", "Ege Trims", "orders@ege.example", "+902320000000");
        assertEquals("Ege Trims", backend.suppliers().get(admin, created.id()).name());
        var edited = backend.suppliers().update(admin, created.id(), created.code(), "Ege Trims & Labels", null, null);
        assertEquals("Ege Trims & Labels", edited.name());
        assertNull(edited.email());
        backend.suppliers().create(admin, "KT", "Karadeniz Tekstil", null, null);
        assertEquals(2, backend.suppliers().list(admin).size());
        assertEquals(1, backend.suppliers().list(admin, 1, 1).size(), "pages of one");
        assertEquals(java.util.Set.of("Ege Trims & Labels", "Karadeniz Tekstil"),
                backend.suppliers().list(admin).stream().map(Supplier::name).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void invalidDuplicateMissingAndForbiddenChangesAreRefused() {
        var first = backend.suppliers().create(admin, "S-1", "First", null, null);
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.suppliers().create(admin, "S-1", "Again", null, null));
        fails(ErrorCode.INVALID_INPUT, () -> backend.suppliers().create(admin, "S-2", "  ", null, null));
        fails(ErrorCode.NOT_FOUND, () -> backend.suppliers().get(admin, 999));
        fails(ErrorCode.NOT_FOUND, () -> backend.suppliers().update(admin, 999, "S-9", "Nobody", null, null));
        var viewer = user("viewer", Role.VIEWER);
        assertEquals(1, backend.suppliers().list(viewer).size(), "a viewer reads suppliers");
        fails(ErrorCode.AUTHORIZATION, () -> backend.suppliers().update(viewer, first.id(), "S-1", "Changed", null, null));
        assertEquals("First", backend.suppliers().get(admin, first.id()).name());
    }
}

package org.libprunus.spring.error.fixture

import org.springframework.security.access.AccessDeniedException
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class AdminController {

    @GetMapping(["/admin-only", "/no-anonymous/admin-only", "/custom-denied/admin-only"])
    @PreAuthorize("hasRole('ADMIN')")
    String adminOnly() {
        "secret"
    }

    @GetMapping("/denied-by-hand")
    String deniedByHand() {
        throw new AccessDeniedException("Access Denied")
    }
}

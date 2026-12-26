package edu.algoventure.controller;

import edu.algoventure.service.GameSyncService;
import edu.algoventure.service.GameSyncService.Status;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/game")
@RequiredArgsConstructor
public class GameSyncController {
    private final GameSyncService sync;

    @GetMapping("/sync-status")
    public ResponseEntity<Status> publicStatus() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sync.publicStatus());
    }

    @GetMapping("/me/sync-status")
    public ResponseEntity<Status> personalStatus(JwtAuthenticationToken auth,
            @RequestAttribute(name = GameSyncService.REQUEST_STATUS, required = false) Status snapshot) {
        // The normal GET already loaded these versions during authentication. A HEAD request
        // or a different servlet mapping may still need the direct lookup.
        if (snapshot == null) snapshot = sync.status(auth.getToken().getClaimAsString("userId"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(snapshot);
    }
}

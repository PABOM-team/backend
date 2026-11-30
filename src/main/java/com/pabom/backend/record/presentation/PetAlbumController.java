package com.pabom.backend.record.presentation;

import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import com.pabom.backend.record.application.service.RecordService;
import com.pabom.backend.record.presentation.docs.PetAlbumControllerDocs;
import com.pabom.backend.record.presentation.response.AlbumResponse;
import com.pabom.backend.record.presentation.response.AlbumSummaryResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(value = "/api/v1/pets/{petId}/album", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class PetAlbumController implements PetAlbumControllerDocs {

    private final RecordService records;

    @Override
    @GetMapping("/summary")
    public ResponseEntity<ApiResponseBody<AlbumSummaryResponse>> summary(
            @PathVariable Long petId, @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        RecordController.requireAuthentication(user, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponseBody.success(records.albumSummary(user.userId(), petId), request));
    }

    @Override
    @GetMapping
    public ResponseEntity<ApiResponseBody<AlbumResponse>> list(
            @PathVariable Long petId, @RequestParam(required = false) String itemCodes,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        RecordController.requireAuthentication(user, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponseBody.success(records.album(user.userId(), petId, itemCodes, cursor, size), request));
    }
}

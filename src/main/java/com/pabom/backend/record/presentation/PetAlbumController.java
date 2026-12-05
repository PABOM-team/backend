package com.pabom.backend.record.presentation;

import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import com.pabom.backend.record.application.service.RecordService;
import com.pabom.backend.record.presentation.docs.PetAlbumControllerDocs;
import com.pabom.backend.record.presentation.docs.PetPhotosControllerDocs;
import com.pabom.backend.record.presentation.response.PetPhotosResponse;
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
@RequestMapping(value = "/api/v1/pets/{petId}", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class PetAlbumController implements PetAlbumControllerDocs, PetPhotosControllerDocs {

    private final RecordService records;

    @Override
    @GetMapping("/photos/summary")
    public ResponseEntity<ApiResponseBody<PetPhotosResponse.Summary>> photosSummary(
            @PathVariable Long petId, @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        RecordController.requireAuthentication(user, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponseBody.success(records.photosSummary(user.userId(), petId), request));
    }

    @Override
    @GetMapping("/photos")
    public ResponseEntity<ApiResponseBody<PetPhotosResponse>> photos(
            @PathVariable Long petId, @RequestParam(required = false) String kind,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "30") int size,
            @RequestParam(required = false) Long startItemId,
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        RecordController.requireAuthentication(user, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponseBody.success(records.photos(user.userId(), petId, kind, cursor, size, startItemId), request));
    }

    @Override
    @GetMapping("/album/summary")
    public ResponseEntity<ApiResponseBody<AlbumSummaryResponse>> summary(
            @PathVariable Long petId, @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        RecordController.requireAuthentication(user, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponseBody.success(records.albumSummary(user.userId(), petId), request));
    }

    @Override
    @GetMapping("/album")
    public ResponseEntity<ApiResponseBody<AlbumResponse>> list(
            @PathVariable Long petId, @RequestParam(required = false) String itemCodes,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        RecordController.requireAuthentication(user, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponseBody.success(records.album(user.userId(), petId, itemCodes, cursor, size), request));
    }
}

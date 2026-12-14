package com.dsaviz.api.profile;

import com.dsaviz.api.account.AuthUser;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ProfileController {

    public record LinkRequest(String handle) {}

    private final ProfileService profiles;

    public ProfileController(ProfileService profiles) {
        this.profiles = profiles;
    }

    /** Public: anyone can view a profile. */
    @GetMapping("/profiles/{username}")
    public ProfileService.ProfileView profile(@PathVariable String username) {
        return profiles.profile(username);
    }

    @PutMapping("/me/platforms/{platform}")
    public ProfileService.PlatformView link(AuthUser user, @PathVariable String platform,
            @RequestBody(required = false) LinkRequest body) {
        return profiles.link(user, platform, body == null ? null : body.handle());
    }

    @PostMapping("/me/platforms/{platform}/refresh")
    public ProfileService.PlatformView refresh(AuthUser user, @PathVariable String platform) {
        return profiles.refresh(user, platform);
    }

    @DeleteMapping("/me/platforms/{platform}")
    public ResponseEntity<Void> unlink(AuthUser user, @PathVariable String platform) {
        profiles.unlink(user, platform);
        return ResponseEntity.noContent().build();
    }
}

package au.org.raid.orcidupdater.hold;

import au.org.raid.orcidupdater.invitation.InvitationRequest;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class HeldSignInController {
    private final HeldSignInService heldSignInService;

    /** Contract operation listHeldSignIns, called by the app for a minter. Errors are mapped by ProblemExceptionHandler. */
    @GetMapping("/held-sign-ins")
    public List<HeldSignInService.HeldSignIn> listHeldSignIns(
            @RequestParam("handle") @Pattern(regexp = InvitationRequest.HANDLE,
                    message = InvitationRequest.HANDLE_MESSAGE) final String handle,
            @AuthenticationPrincipal final Jwt minter) {
        return heldSignInService.find(handle, minter.getTokenValue());
    }
}

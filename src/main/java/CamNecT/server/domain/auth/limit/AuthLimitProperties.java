package CamNecT.server.domain.auth.limit;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("app.auth.rate-limit")
public record AuthLimitProperties(
        @Min(1) @DefaultValue("120") int loginPerCaller,
        @Min(1) @DefaultValue("12") int loginPerAccount,
        @Min(1) @DefaultValue("60") int mailPerCaller,
        @Min(1) @DefaultValue("8") int mailPerRecipient,
        @Min(1) @DefaultValue("500") int mailTotal,
        @Min(1) @DefaultValue("1200") int loginPerSharedProxy,
        @Min(1) @DefaultValue("500") int mailPerSharedProxy
) {}

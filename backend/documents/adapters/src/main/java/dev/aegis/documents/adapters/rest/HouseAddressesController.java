package dev.aegis.documents.adapters.rest;

import dev.aegis.documents.application.api.HouseAddressSettings;
import dev.aegis.documents.application.api.HouseAddressSettings.HouseAddressView;
import dev.aegis.shared.Actor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The household's house addresses, which let the automatic classification recognize the house (ADR-0004). */
@RestController
@RequestMapping("/api/house-addresses")
@Tag(name = "house addresses")
public class HouseAddressesController {
    private final HouseAddressSettings houses;

    public HouseAddressesController(HouseAddressSettings houses) {
        this.houses = houses;
    }

    /** The complete list; an empty list stores that documents name no house address. */
    public record HouseAddressesRequest(@NotNull List<String> addresses, long expectedVersion) {
    }

    /**
     * {@code source} is {@code HOUSEHOLD} once a member stored the list, {@code CONFIGURATION} while the
     * installation's configured addresses apply, and {@code NONE} without either. {@code version} is 0 until stored.
     */
    public record HouseAddressesDto(List<String> addresses,
            @Schema(allowableValues = {"HOUSEHOLD", "CONFIGURATION", "NONE"}) String source, long version,
            @Schema(nullable = true) String changedBy, @Schema(nullable = true) Instant changedAt) {
        static HouseAddressesDto from(HouseAddressView view) {
            return new HouseAddressesDto(view.addresses(), view.source().name(), view.version(),
                    view.changedBy() == null ? null : view.changedBy().value().toString(), view.changedAt());
        }
    }

    @Operation(operationId = "getHouseAddresses", summary = "The addresses documents use for the household's house")
    @GetMapping
    public HouseAddressesDto get(Actor actor) {
        return HouseAddressesDto.from(houses.houseAddresses(actor));
    }

    @Operation(operationId = "replaceHouseAddresses", summary = "Replace the household's house addresses")
    @PutMapping
    public HouseAddressesDto replace(Actor actor, @Valid @RequestBody HouseAddressesRequest body) {
        return HouseAddressesDto.from(houses.replaceHouseAddresses(actor, body.addresses(), body.expectedVersion()));
    }
}

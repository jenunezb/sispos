package proyecto.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record ConfigurarVentaAnulacionPinDTO(
        @NotNull(message = "La sede es obligatoria")
        Long sedeId,

        @NotBlank(message = "El PIN nuevo es obligatorio")
        @Pattern(regexp = "\\d{4}", message = "El PIN debe tener exactamente 4 digitos numericos")
        String pinNuevo
) {
}

package proyecto.dto;

import jakarta.validation.constraints.NotBlank;

public record VentaAnulacionPinDTO(
        @NotBlank(message = "El PIN es obligatorio")
        String pin
) {
}

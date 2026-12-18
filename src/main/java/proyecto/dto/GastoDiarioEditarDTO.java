package proyecto.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import proyecto.entidades.ModoPago;

public record GastoDiarioEditarDTO(
        @NotBlank(message = "La descripción es obligatoria")
        @Size(max = 255, message = "La descripción admite hasta 255 caracteres")
        String descripcion,

        @NotNull(message = "El valor es obligatorio")
        @Positive(message = "El valor debe ser mayor a 0")
        Double valor,

        @NotNull(message = "El modo de pago es obligatorio")
        ModoPago modoPago,

        @NotNull(message = "La versión del gasto es obligatoria")
        @PositiveOrZero
        Long version
) {
}

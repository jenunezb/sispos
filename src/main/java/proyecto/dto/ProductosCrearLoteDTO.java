package proyecto.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record ProductosCrearLoteDTO(
        @NotNull(message = "Debe seleccionar una sede") Long sedeId,
        @NotEmpty(message = "Debe agregar al menos un producto")
        List<@NotNull(message = "La fila no puede ser nula") @Valid ProductoCrearDTO> productos
) {
}

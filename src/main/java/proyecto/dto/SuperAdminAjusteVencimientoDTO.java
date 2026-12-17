package proyecto.dto;

import java.time.Instant;
import java.time.LocalDate;

public record SuperAdminAjusteVencimientoDTO(
        LocalDate fechaAnterior,
        LocalDate fechaNueva,
        String motivo,
        String registradoPor,
        Instant registradoEn
) {
}

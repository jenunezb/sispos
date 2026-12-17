package proyecto.dto;

import java.time.LocalDate;

public record SuperAdminCambiarVencimientoDTO(LocalDate fechaProximoVencimiento, String motivo) {
}

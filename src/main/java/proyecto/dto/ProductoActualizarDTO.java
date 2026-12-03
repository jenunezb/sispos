package proyecto.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.Map;

public record ProductoActualizarDTO(@NotNull(message = "El código del producto es obligatorio")
                                     Long codigo,

                                    @NotBlank(message = "El nombre es obligatorio")
                                     String nombre,

                                    String descripcion,

                                     @PositiveOrZero
                                     Double precioProduccion,

                                    @NotNull
                                     @Positive
                                     Double precioVenta,

                                    String categoria,

                                    Boolean estado,
                                    @Size(max = 100, message = "El código de barras admite máximo 100 caracteres")
                                    String codigoBarras,
                                    Boolean controlaStock,
                                    Map<Long, @NotNull @PositiveOrZero @Digits(integer = 10, fraction = 0)
                                    @DecimalMax("2147483647") BigDecimal> existenciasPorSede) {
    public ProductoActualizarDTO(Long codigo, String nombre, String descripcion, Double precioProduccion,
                                 Double precioVenta, String categoria, Boolean estado, String codigoBarras) {
        this(codigo, nombre, descripcion, precioProduccion, precioVenta, categoria, estado, codigoBarras, null, null);
    }
}

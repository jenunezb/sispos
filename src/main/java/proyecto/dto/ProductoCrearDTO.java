package proyecto.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record ProductoCrearDTO(
        @NotBlank(message = "El nombre es obligatorio")
        @Size(max = 100, message = "El nombre admite máximo 100 caracteres")
        String nombre,
        @Size(max = 255, message = "La descripción admite máximo 255 caracteres")
        String descripcion,
        @PositiveOrZero(message = "El precio de producción debe ser mayor o igual a 0")
        Double precioProduccion,
        @NotNull(message = "El precio de venta es obligatorio")
        @Positive(message = "El precio de venta debe ser mayor a 0")
        Double precioVenta,
        @Size(max = 50, message = "La categoría admite máximo 50 caracteres")
        String categoria,
        Long sedeId,
        @Size(max = 100, message = "El código de barras admite máximo 100 caracteres")
        String codigoBarras,
        @PositiveOrZero(message = "La existencia inicial debe ser mayor o igual a 0")
        @Digits(integer = 10, fraction = 0, message = "La existencia inicial debe ser un número entero")
        @DecimalMax(value = "2147483647", message = "La existencia inicial supera el máximo permitido")
        BigDecimal existenciaInicial,
        Boolean controlaStock
) {
    public ProductoCrearDTO(String nombre, String descripcion, Double precioProduccion, Double precioVenta,
                            String categoria, Long sedeId, String codigoBarras, BigDecimal existenciaInicial) {
        this(nombre, descripcion, precioProduccion, precioVenta, categoria, sedeId, codigoBarras, existenciaInicial, null);
    }

    public ProductoCrearDTO(String nombre, String descripcion, Double precioProduccion, Double precioVenta,
                            String categoria, Long sedeId, String codigoBarras) {
        this(nombre, descripcion, precioProduccion, precioVenta, categoria, sedeId, codigoBarras, null);
    }
}

package proyecto.servicios.implementacion;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InformeProductosDiarioService {
    private static final ZoneId COLOMBIA = ZoneId.of("America/Bogota");
    private final JdbcTemplate jdbc;

    public record Fechas(LocalDate primera, LocalDate hoy) {}
    public record Producto(long codigo, String nombre, Integer stockInicial, long entradas, long salidas,
                           long perdidas, long vendidas, Integer stockFinal, BigDecimal precioMinimo,
                           BigDecimal precioMaximo, BigDecimal totalVendido) {}
    public record Informe(LocalDate fecha, boolean enCurso, List<Producto> productos, BigDecimal totalVendido) {}

    public Fechas fechas(long sedeId) {
        LocalDate hoy = LocalDate.now(COLOMBIA);
        LocalDate primera = jdbc.queryForObject("""
                SELECT LEAST(
                    (SELECT min(fecha)::date FROM venta WHERE sede_id=?),
                    (SELECT min(fecha)::date FROM movimiento_inventario WHERE sede_id=?),
                    (SELECT min(m.fecha)::date FROM movimiento_stock_producto m
                     JOIN inventario i ON i.id=m.inventario_id WHERE i.sede_id=?),
                    CAST(? AS date)
                )
                """, LocalDate.class, sedeId, sedeId, sedeId, hoy);
        return new Fechas(primera, hoy);
    }

    public Informe detalle(long sedeId, LocalDate fecha) {
        LocalDateTime ahora = LocalDateTime.now(COLOMBIA);
        if (fecha.isAfter(ahora.toLocalDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selecciona una fecha hasta hoy");
        }
        boolean enCurso = fecha.equals(ahora.toLocalDate());
        LocalDateTime fin = enCurso ? ahora : fecha.plusDays(1).atStartOfDay();
        List<Producto> productos = jdbc.query(DETALLE, (rs, fila) -> new Producto(
                rs.getLong("codigo"), rs.getString("nombre"), rs.getObject("inicial", Integer.class),
                rs.getLong("entradas"), rs.getLong("salidas"), rs.getLong("perdidas"), rs.getLong("vendidas"),
                rs.getObject("cierre", Integer.class), rs.getBigDecimal("precio_minimo"),
                rs.getBigDecimal("precio_maximo"), rs.getBigDecimal("total_vendido")),
                sedeId, fecha.atStartOfDay(), fin, enCurso);
        BigDecimal total = productos.stream().map(Producto::totalVendido).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Informe(fecha, enCurso, productos, total);
    }

    private static final String DETALLE = """
            WITH periodo AS (
                SELECT CAST(? AS bigint) sede, CAST(? AS timestamp) inicio,
                       CAST(? AS timestamp) fin, CAST(? AS boolean) hoy
            ), ventas AS (
                SELECT d.producto_id,
                       sum(d.cantidad) FILTER (WHERE v.anulado = false) vendidas,
                       min(d.precio_unitario::numeric) FILTER (WHERE v.anulado = false) precio_minimo,
                       max(d.precio_unitario::numeric) FILTER (WHERE v.anulado = false) precio_maximo,
                       sum(coalesce(d.subtotal::numeric, d.cantidad * d.precio_unitario::numeric))
                           FILTER (WHERE v.anulado = false) total_vendido
                FROM periodo q JOIN venta v ON v.sede_id=q.sede AND v.fecha>=q.inicio AND v.fecha<q.fin
                JOIN detalle_venta d ON d.venta_id=v.id
                LEFT JOIN vendedor vendedor ON vendedor.codigo=v.vendedor_id
                WHERE d.producto_id IS NOT NULL AND vendedor.tipo_perfil IS DISTINCT FROM 'PRODUCCION'
                GROUP BY d.producto_id
            ), movimientos AS (
                SELECT m.producto_id, min(m.fecha) primera,
                       sum(m.cantidad) FILTER (WHERE m.fecha>=q.inicio AND m.tipo='ENTRADA') entradas,
                       sum(m.cantidad) FILTER (WHERE m.fecha>=q.inicio AND m.tipo='PERDIDA') perdidas,
                       sum(m.cantidad) FILTER (WHERE m.fecha>=q.inicio AND m.tipo='SALIDA'
                           AND upper(coalesce(m.observacion,'')) NOT LIKE '%VENTA%') salidas,
                       bool_or(m.fecha>=q.inicio) tuvo_movimientos
                FROM periodo q JOIN movimiento_inventario m ON m.sede_id=q.sede AND m.fecha<q.fin
                GROUP BY m.producto_id
            )
            SELECT p.codigo, p.nombre,
                   CASE WHEN NOT receta.tiene_receta AND (NOT q.hoy OR p.controla_stock)
                        THEN antes.stock_nuevo::integer END inicial,
                   coalesce(hoy.entradas, m.entradas, 0) entradas,
                   coalesce(hoy.salidas, m.salidas, 0) salidas,
                   coalesce(hoy.perdidas, m.perdidas, 0) perdidas,
                   coalesce(v.vendidas, 0) vendidas,
                   CASE WHEN NOT receta.tiene_receta AND q.hoy AND p.controla_stock THEN i.stock_actual
                        WHEN NOT receta.tiene_receta AND NOT q.hoy THEN ultimo.stock_nuevo::integer END cierre,
                   coalesce(v.precio_minimo, CASE WHEN q.hoy THEN p.precio_venta::numeric END) precio_minimo,
                   coalesce(v.precio_maximo, CASE WHEN q.hoy THEN p.precio_venta::numeric END) precio_maximo,
                   coalesce(v.total_vendido, 0) total_vendido
            FROM periodo q JOIN sede s ON s.id=q.sede
            JOIN producto p ON p.empresa_id=s.empresa_id
            LEFT JOIN inventario i ON i.sede_id=s.id AND i.producto_id=p.codigo
            LEFT JOIN ventas v ON v.producto_id=p.codigo
            LEFT JOIN movimientos m ON m.producto_id=p.codigo
            CROSS JOIN LATERAL (
                SELECT EXISTS(SELECT 1 FROM producto_materia_prima r WHERE r.producto_id=p.codigo) tiene_receta
            ) receta
            LEFT JOIN LATERAL (
                SELECT h.stock_nuevo FROM movimiento_stock_producto h
                WHERE h.inventario_id=i.id AND h.fecha<q.inicio
                ORDER BY h.fecha DESC,h.id DESC LIMIT 1
            ) antes ON NOT receta.tiene_receta
            LEFT JOIN LATERAL (
                SELECT h.stock_nuevo,h.fecha FROM movimiento_stock_producto h
                WHERE h.inventario_id=i.id AND h.fecha<q.fin
                ORDER BY h.fecha DESC,h.id DESC LIMIT 1
            ) ultimo ON true
            LEFT JOIN LATERAL (
                SELECT sum(h.stock_nuevo-h.stock_anterior) FILTER (WHERE h.tipo='ENTRADA') entradas,
                       sum(h.stock_anterior-h.stock_nuevo) FILTER (WHERE h.tipo='PERDIDA') perdidas,
                       sum(h.stock_anterior-h.stock_nuevo) FILTER (WHERE h.tipo='SALIDA_MANUAL') salidas
                FROM movimiento_stock_producto h
                WHERE h.inventario_id=i.id AND h.fecha>=q.inicio AND h.fecha<q.fin
            ) hoy ON NOT receta.tiene_receta
            WHERE (p.activo AND i.id IS NOT NULL AND (q.hoy OR ultimo.fecha IS NOT NULL OR m.primera IS NOT NULL))
               OR v.producto_id IS NOT NULL OR m.tuvo_movimientos OR ultimo.fecha>=q.inicio
            ORDER BY lower(p.nombre),p.codigo
            """;
}

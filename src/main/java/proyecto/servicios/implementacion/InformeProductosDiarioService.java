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
    public record Producto(long codigo, String nombre, BigDecimal stockInicial, BigDecimal entradas,
                           BigDecimal salidas, BigDecimal perdidas, long vendidas, BigDecimal stockFinal,
                           BigDecimal precioMinimo, BigDecimal precioMaximo, BigDecimal totalVendido,
                           boolean stockCompartido, BigDecimal unidadesEnOtrasVentas,
                           DisponibilidadReceta disponibilidadReceta) {}
    public record DisponibilidadReceta(BigDecimal inicial, BigDecimal alCorte, String insumos) {}
    public record Informe(LocalDate fecha, boolean enCurso, List<Producto> productos, BigDecimal totalVendido) {}

    public Fechas fechas(long sedeId) {
        LocalDate hoy = LocalDate.now(COLOMBIA);
        LocalDate primera = jdbc.queryForObject("""
                SELECT LEAST(
                    (SELECT min(fecha)::date FROM venta WHERE sede_id=?),
                    (SELECT min(fecha)::date FROM movimiento_inventario WHERE sede_id=?),
                    (SELECT min(m.fecha)::date FROM movimiento_stock_producto m
                     JOIN inventario i ON i.id=m.inventario_id WHERE i.sede_id=?),
                    (SELECT min(m.fecha)::date FROM materia_prima_sede ms
                     JOIN movimiento_materia_prima m ON m.materia_prima_sede_id=ms.id WHERE ms.sede_id=?),
                    CAST(? AS date)
                )
                """, LocalDate.class, sedeId, sedeId, sedeId, sedeId, hoy);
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
                rs.getLong("codigo"), rs.getString("nombre"), rs.getBigDecimal("inicial"),
                rs.getBigDecimal("entradas"), rs.getBigDecimal("salidas"), rs.getBigDecimal("perdidas"),
                rs.getLong("vendidas"), rs.getBigDecimal("cierre"), rs.getBigDecimal("precio_minimo"),
                rs.getBigDecimal("precio_maximo"), rs.getBigDecimal("total_vendido"),
                rs.getBoolean("stock_compartido"), rs.getBigDecimal("otras_ventas"),
                rs.getBoolean("muestra_porciones")
                        ? new DisponibilidadReceta(rs.getBigDecimal("porciones_iniciales"),
                                                   rs.getBigDecimal("porciones_al_corte"),
                                                   rs.getString("insumos_receta"))
                        : null),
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
            ), recetas AS (
                SELECT p.codigo AS producto_id, r.materia_prima_id, r.ml_consumidos::numeric AS consumo,
                       lower(btrim(p.nombre)) AS nombre_producto, mp.nombre AS nombre_insumo
                FROM periodo q JOIN sede s ON s.id=q.sede
                JOIN producto p ON p.empresa_id=s.empresa_id
                JOIN producto_materia_prima r ON r.producto_id=p.codigo
                LEFT JOIN materia_prima mp ON mp.codigo=r.materia_prima_id
                    AND (mp.empresa_id IS NULL OR mp.empresa_id=s.empresa_id)
            ), saldos_insumos AS (
                SELECT mp.codigo AS materia_prima_id, ms.id, mp.nombre, mp.unidad_base,
                       ms.cantidad_actual_ml, ms.activa AND mp.activa AS activo,
                       antes.stock_nuevo::numeric AS inicial, cierre.stock_nuevo::numeric AS cierre
                FROM periodo q JOIN sede s ON s.id=q.sede
                JOIN materia_prima_sede ms ON ms.sede_id=s.id
                JOIN materia_prima mp ON mp.codigo=ms.materia_prima_id
                JOIN (SELECT DISTINCT materia_prima_id FROM recetas) r ON r.materia_prima_id=mp.codigo
                LEFT JOIN LATERAL (
                    SELECT h.stock_nuevo FROM movimiento_materia_prima h
                    WHERE h.materia_prima_sede_id=ms.id AND h.fecha<q.inicio
                    ORDER BY h.fecha DESC,h.id DESC LIMIT 1
                ) antes ON true
                LEFT JOIN LATERAL (
                    SELECT h.stock_nuevo FROM movimiento_materia_prima h
                    WHERE h.materia_prima_sede_id=ms.id AND h.fecha<q.fin
                    ORDER BY h.fecha DESC,h.id DESC LIMIT 1
                ) cierre ON NOT q.hoy
                WHERE mp.empresa_id IS NULL OR mp.empresa_id=s.empresa_id
            ), capacidad_receta AS (
                SELECT r.producto_id, string_agg(r.nombre_insumo, ', ' ORDER BY r.nombre_insumo) AS insumos,
                       CASE WHEN count(i.inicial)=count(*) AND bool_and(r.consumo>0)
                            THEN min(div(greatest(i.inicial,0),nullif(r.consumo,0))) END AS inicial,
                       CASE WHEN NOT bool_and(r.consumo>0) THEN NULL
                            WHEN q.hoy THEN min(CASE WHEN i.activo THEN
                                div(greatest(i.cantidad_actual_ml::numeric,0),nullif(r.consumo,0)) ELSE 0 END)
                            WHEN count(i.cierre)=count(*)
                            THEN min(div(greatest(i.cierre,0),nullif(r.consumo,0))) END AS cierre
                FROM recetas r CROSS JOIN periodo q
                LEFT JOIN saldos_insumos i ON i.materia_prima_id=r.materia_prima_id
                GROUP BY r.producto_id,q.hoy
            ), existencias_compartidas AS (
                SELECT r.producto_id, i.id, i.cantidad_actual_ml, i.inicial, i.cierre
                FROM recetas r JOIN saldos_insumos i ON i.materia_prima_id=r.materia_prima_id
                -- Una pieza ya preparada tiene una receta de un solo insumo del mismo nombre.
                WHERE r.consumo=1 AND lower(btrim(i.nombre))=r.nombre_producto
                  AND coalesce(nullif(upper(btrim(i.unidad_base)),''),'UNIDAD') IN ('UNIDAD','UNIDADES','UN','UND')
                  AND NOT EXISTS (
                      SELECT 1 FROM recetas otro WHERE otro.producto_id=r.producto_id
                        AND otro.materia_prima_id<>r.materia_prima_id
                  )
            )
            SELECT p.codigo, p.nombre,
                   CASE WHEN compartido.id IS NOT NULL THEN compartido.inicial
                        WHEN receta.producto_id IS NULL AND (NOT q.hoy OR p.controla_stock)
                        THEN antes.stock_nuevo::numeric END inicial,
                   CASE WHEN compartido.id IS NOT NULL THEN coalesce(dia_compartido.entradas, 0)
                        ELSE coalesce(hoy.entradas, m.entradas, 0)::numeric END entradas,
                   CASE WHEN compartido.id IS NOT NULL THEN coalesce(dia_compartido.salidas, 0)
                        ELSE coalesce(hoy.salidas, m.salidas, 0)::numeric END salidas,
                   CASE WHEN compartido.id IS NOT NULL THEN coalesce(dia_compartido.perdidas, 0)
                        ELSE coalesce(hoy.perdidas, m.perdidas, 0)::numeric END perdidas,
                   coalesce(v.vendidas, 0) vendidas,
                   CASE WHEN compartido.id IS NOT NULL AND q.hoy THEN compartido.cantidad_actual_ml::numeric
                        WHEN compartido.id IS NOT NULL THEN compartido.cierre
                        WHEN receta.producto_id IS NULL AND q.hoy AND p.controla_stock THEN i.stock_actual
                        WHEN receta.producto_id IS NULL AND NOT q.hoy THEN ultimo.stock_nuevo::numeric END cierre,
                   coalesce(v.precio_minimo, CASE WHEN q.hoy THEN p.precio_venta::numeric END) precio_minimo,
                   coalesce(v.precio_maximo, CASE WHEN q.hoy THEN p.precio_venta::numeric END) precio_maximo,
                   coalesce(v.total_vendido, 0) total_vendido,
                   compartido.id IS NOT NULL stock_compartido,
                   coalesce(dia_compartido.otras_ventas, 0) otras_ventas,
                   receta.producto_id IS NOT NULL AND compartido.id IS NULL muestra_porciones,
                   receta.inicial porciones_iniciales, receta.cierre porciones_al_corte, receta.insumos insumos_receta
            FROM periodo q JOIN sede s ON s.id=q.sede
            JOIN producto p ON p.empresa_id=s.empresa_id
            LEFT JOIN inventario i ON i.sede_id=s.id AND i.producto_id=p.codigo
            LEFT JOIN ventas v ON v.producto_id=p.codigo
            LEFT JOIN movimientos m ON m.producto_id=p.codigo
            LEFT JOIN existencias_compartidas compartido ON compartido.producto_id=p.codigo
            LEFT JOIN capacidad_receta receta ON receta.producto_id=p.codigo
            LEFT JOIN LATERAL (
                SELECT h.stock_nuevo FROM movimiento_stock_producto h
                WHERE h.inventario_id=i.id AND h.fecha<q.inicio
                ORDER BY h.fecha DESC,h.id DESC LIMIT 1
            ) antes ON receta.producto_id IS NULL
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
            ) hoy ON receta.producto_id IS NULL
            LEFT JOIN LATERAL (
                SELECT sum((h.stock_nuevo-h.stock_anterior)::numeric) FILTER (WHERE h.tipo='ENTRADA') entradas,
                       sum((h.stock_anterior-h.stock_nuevo)::numeric) FILTER (WHERE h.tipo='PERDIDA') perdidas,
                       sum((h.stock_anterior-h.stock_nuevo)::numeric) FILTER (WHERE h.tipo='SALIDA_MANUAL') salidas,
                       sum((h.stock_anterior-h.stock_nuevo)::numeric) FILTER (
                           WHERE h.tipo IN ('VENTA_UNITARIA','VENTA_COMBO','ANULACION_VENTA')
                             AND h.producto_id IS NOT NULL AND h.producto_id<>p.codigo
                       ) otras_ventas
                FROM movimiento_materia_prima h
                WHERE h.materia_prima_sede_id=compartido.id AND h.fecha>=q.inicio AND h.fecha<q.fin
            ) dia_compartido ON compartido.id IS NOT NULL
            WHERE (p.activo AND i.id IS NOT NULL AND (q.hoy OR ultimo.fecha IS NOT NULL
                   OR m.primera IS NOT NULL OR receta.cierre IS NOT NULL OR compartido.cierre IS NOT NULL))
               OR v.producto_id IS NOT NULL OR m.tuvo_movimientos OR ultimo.fecha>=q.inicio
            ORDER BY lower(p.nombre),p.codigo
            """;
}

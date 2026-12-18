package proyecto.servicios.implementacion;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import proyecto.controladores.AdministradorController;
import proyecto.dto.DetalleVentaDTO;
import proyecto.dto.ProductoCrearDTO;
import proyecto.dto.VentaRecuestDTO;
import proyecto.entidades.Administrador;
import proyecto.entidades.Empresa;
import proyecto.entidades.ModoPago;
import proyecto.entidades.Sede;
import proyecto.entidades.Venta;
import proyecto.excepciones.GlobalExceptionHandler;
import proyecto.servicios.interfaces.InventarioServicio;
import proyecto.servicios.interfaces.MesaEstadoServicio;
import proyecto.servicios.interfaces.ProductoServicio;
import proyecto.servicios.interfaces.VentaServicio;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DataJpaTest(properties = {
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
})
@Import({ProductoServicioImpl.class, InventarioServicioImpl.class, VentaServicioImpl.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ProductoCargaPersistenceTest {
    private static final AtomicLong NIT = new AtomicLong(900050000);
    private static final String TOKEN = "Bearer prueba";

    @Autowired ProductoServicio productos;
    @Autowired InventarioServicio inventario;
    @Autowired VentaServicio ventas;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactionManager;
    @MockBean NotificacionStockMinimoService notificaciones;
    @MockBean AdministradorAccesoService acceso;
    @MockBean MesaEstadoServicio mesas;
    private Administrador administrador;
    private MockMvc mvc;
    private long sedeId;
    private long otraSedeId;

    @BeforeEach
    void configurar() {
        new TransactionTemplate(transactionManager).executeWithoutResult(estado -> {
            Empresa empresa = new Empresa();
            empresa.setNit(NIT.incrementAndGet());
            empresa.setNombre("Empresa de prueba");
            em.persist(empresa);

            Sede sede = new Sede();
            sede.setEmpresa(empresa);
            em.persist(sede);
            sedeId = sede.getId();

            Sede otraSede = new Sede();
            otraSede.setEmpresa(empresa);
            em.persist(otraSede);
            otraSedeId = otraSede.getId();
        });
        administrador = new Administrador();
        when(acceso.obtenerAdministradorAutenticado(TOKEN)).thenReturn(administrador);
        var controlador = new AdministradorController(
                null, null, productos, null, null, null, acceso, null, null, null, null, null);
        mvc = MockMvcBuilders.standaloneSetup(controlador)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void guardaExistenciaComoEntradaEnLaSedeYPermiteOmitirDescripcionYExistencia() throws Exception {
        mvc.perform(post("/api/administrador/productos/lote").header("Authorization", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sedeId":%d,"productos":[
                                  {"nombre":"Café","categoria":"Bebidas","codigoBarras":"00123",
                                   "precioProduccion":1000,"precioVenta":3500,"existenciaInicial":7},
                                  {"nombre":"Pan","precioVenta":2000}
                                ]}
                                """.formatted(sedeId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.respuesta.length()").value(2))
                .andExpect(jsonPath("$.respuesta[0].codigoBarras").value("00123"))
                .andExpect(jsonPath("$.respuesta[0].descripcion").isEmpty());

        assertEquals(2, cantidad("SELECT count(*) FROM inventario WHERE sede_id = ?", sedeId));
        assertEquals(0, cantidad("SELECT count(*) FROM inventario WHERE sede_id = ?", otraSedeId));
        assertEquals(7, cantidad("SELECT sum(stock_actual) FROM inventario WHERE sede_id = ?", sedeId));
        assertEquals(7, cantidad("SELECT sum(entradas) FROM inventario WHERE sede_id = ?", sedeId));
        assertEquals(7, cantidad("""
                SELECT sum(cantidad) FROM movimiento_inventario
                WHERE sede_id = ? AND tipo = 'ENTRADA' AND observacion = 'Existencia inicial'
                """, sedeId));
        assertEquals(1, cantidad("""
                SELECT count(*) FROM movimiento_stock_producto m JOIN inventario i ON m.inventario_id = i.id
                WHERE i.sede_id = ? AND m.tipo = 'ENTRADA' AND m.stock_anterior = 0 AND m.stock_nuevo = 7
                """, sedeId));
    }

    @Test
    void revierteProductosInventariosYMovimientosSiUnaFilaPosteriorRepiteCodigo() throws Exception {
        mvc.perform(post("/api/administrador/productos/lote").header("Authorization", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sedeId":%d,"productos":[
                                  {"nombre":"Café","codigoBarras":"00123","precioVenta":3500,"existenciaInicial":7},
                                  {"nombre":"Pan","codigoBarras":" 00123 ","precioVenta":2000}
                                ]}
                                """.formatted(sedeId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.respuesta").value("Fila 2: El código de barras ya pertenece a otro producto de la empresa"));

        assertEquals(0, cantidad("SELECT count(*) FROM inventario WHERE sede_id = ?", sedeId));
        assertEquals(0, cantidad("SELECT count(*) FROM movimiento_inventario WHERE sede_id = ?", sedeId));
        assertEquals(0, cantidad("""
                SELECT count(*) FROM producto WHERE empresa_id = (SELECT empresa_id FROM sede WHERE id = ?)
                """, sedeId));
    }

    @Test
    void rechazaCantidadesDecimalesNegativasYFueraDeRango() throws Exception {
        for (String invalida : new String[]{"0.5", "-1", "2147483648"}) {
            mvc.perform(post("/api/administrador/productos/lote").header("Authorization", TOKEN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"sedeId":%d,"productos":[
                                      {"nombre":"Café","precioVenta":3500,"existenciaInicial":%s}
                                    ]}
                                    """.formatted(sedeId, invalida)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.respuesta").value(org.hamcrest.Matchers.startsWith("Fila 1:")));
        }
        assertEquals(0, cantidad("SELECT count(*) FROM inventario WHERE sede_id = ?", sedeId));
    }

    @Test
    void conservaAltaIndividualConInventarioEnCero() throws Exception {
        mvc.perform(post("/api/administrador/crearProducto").header("Authorization", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sedeId":%d,"nombre":"Pan","descripcion":"Individual",
                                 "precioProduccion":500,"precioVenta":2000}
                                """.formatted(sedeId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nombre").value("Pan"));

        assertEquals(1, cantidad("SELECT count(*) FROM inventario WHERE sede_id = ? AND stock_actual = 0", sedeId));
        assertEquals(0, cantidad("SELECT count(*) FROM movimiento_inventario WHERE sede_id = ?", sedeId));
    }

    @Test
    void exigeAccesoASedeAntesDeGuardar() throws Exception {
        doThrow(new IllegalArgumentException("Sede sin acceso"))
                .when(acceso).validarAccesoASede(administrador, sedeId);
        mvc.perform(post("/api/administrador/productos/lote").header("Authorization", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sedeId":%d,"productos":[{"nombre":"Café","precioVenta":3500}]}
                                """.formatted(sedeId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.respuesta").value("Sede sin acceso"));

        assertEquals(0, cantidad("SELECT count(*) FROM inventario WHERE sede_id = ?", sedeId));
    }

    @Test
    void creaProductoSinStockYSoloPermiteVenderloEnUnaSedeVinculada() throws Exception {
        prepararAdministradorDeVentas();
        var producto = productos.crearProducto(new ProductoCrearDTO(
                "Servicio", null, 0D, 5000D, null, sedeId, "031", null, false));
        assertFalse(producto.controlaStock());
        assertFalse(inventario.listarPorSede(sedeId).get(0).controlaStock());
        assertThrows(IllegalArgumentException.class, () -> vender(producto.codigo(), otraSedeId, 10));

        var venta = vender(producto.codigo(), sedeId, 10);
        assertEquals(50000D, venta.getTotal());
        assertFalse(venta.getDetalles().get(0).isControloStockAlVender());
        assertEquals(0, inventario.listarPorSede(sedeId).get(0).stockActual());
        assertEquals(0, cantidad("SELECT count(*) FROM movimiento_inventario WHERE sede_id = ?", sedeId));
        assertEquals(0, cantidad("""
                SELECT COUNT(*) FROM movimiento_stock_producto m JOIN inventario i ON i.id = m.inventario_id
                WHERE i.sede_id = ?
                """, sedeId));
    }

    @Test
    void reactivaConConteoCompletoYConservaElModoDeLasVentasPrevias() throws Exception {
        prepararAdministradorDeVentas();
        var producto = productos.crearProducto(new ProductoCrearDTO(
                "Cargo", null, 0D, 5000D, null, sedeId, null, BigDecimal.valueOf(8)));
        long id = producto.codigo();
        inventario.registrarEntrada(id, otraSedeId, 5);
        var ventaConStock = vender(id, sedeId, 2);
        assertTrue(ventaConStock.getDetalles().get(0).isControloStockAlVender());

        cambiarControlStock(id, ", \"controlaStock\": false").andExpect(status().isOk())
                .andExpect(jsonPath("$.controlaStock").value(false));
        cambiarControlStock(id, "").andExpect(status().isOk()).andExpect(jsonPath("$.controlaStock").value(false));
        var ventaSinStock = vender(id, sedeId, 20);
        assertEquals(6, inventario.obtenerPorProductoYSede(id, sedeId).stockActual());
        ventas.cambiarEstadoVentaSistema(ventaConStock.getId(), false);
        assertEquals(8, inventario.obtenerPorProductoYSede(id, sedeId).stockActual());
        ventas.cambiarEstadoVentaSistema(ventaConStock.getId(), true);
        assertEquals(6, inventario.obtenerPorProductoYSede(id, sedeId).stockActual());

        mvc.perform(get("/api/administrador/productos/{id}/sedes-control-stock", id).header("Authorization", TOKEN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        cambiarControlStock(id, ", \"controlaStock\": true, \"existenciasPorSede\": {\"%d\": 3}".formatted(sedeId))
                .andExpect(status().isBadRequest());
        assertFalse(productos.obtenerProductoPorCodigo(id).controlaStock());
        cambiarControlStock(id, ", \"controlaStock\": true, \"existenciasPorSede\": {\"%d\": 3, \"%d\": 0}"
                .formatted(sedeId, otraSedeId)).andExpect(status().isOk()).andExpect(jsonPath("$.controlaStock").value(true));
        assertEquals(1, cantidad("""
                SELECT COUNT(*) FROM movimiento_stock_producto m JOIN inventario i ON i.id = m.inventario_id
                WHERE i.sede_id = ? AND m.tipo = 'REACTIVACION_CONTROL_STOCK'
                """, sedeId));
        ventas.cambiarEstadoVentaSistema(ventaSinStock.getId(), false);
        ventas.cambiarEstadoVentaSistema(ventaSinStock.getId(), true);
        assertEquals(3, inventario.obtenerPorProductoYSede(id, sedeId).stockActual());
        assertEquals(0, inventario.obtenerPorProductoYSede(id, otraSedeId).stockActual());
        assertThrows(RuntimeException.class, () -> vender(id, sedeId, 4));
        vender(id, sedeId, 1);
        assertEquals(2, inventario.obtenerPorProductoYSede(id, sedeId).stockActual());
    }

    private void prepararAdministradorDeVentas() {
        administrador.setCorreo("admin-stock-" + sedeId + "@example.com");
        administrador.setPassword("prueba");
        administrador.setEsSuperAdmin(true);
        new TransactionTemplate(transactionManager).executeWithoutResult(estado -> em.persist(administrador));
    }

    private Venta vender(long producto, long sede, int unidades) {
        return ventas.crearVentaAutenticada(new VentaRecuestDTO(administrador.getCorreo(), sede, null,
                List.of(new DetalleVentaDTO(producto, null, null, unidades)), ModoPago.EFECTIVO, null, null, null),
                "administrador");
    }

    private ResultActions cambiarControlStock(long id, String campos) throws Exception {
        return mvc.perform(put("/api/administrador/productos").header("Authorization", TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(("{\"codigo\":%d,\"nombre\":\"Cargo\",\"precioVenta\":5000,\"estado\":true%s}")
                        .formatted(id, campos)));
    }

    private int cantidad(String consulta, long id) {
        return jdbc.queryForObject(consulta, Integer.class, id);
    }
}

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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import proyecto.controladores.AdministradorController;
import proyecto.entidades.Administrador;
import proyecto.entidades.Empresa;
import proyecto.entidades.Sede;
import proyecto.excepciones.GlobalExceptionHandler;
import proyecto.servicios.interfaces.ProductoServicio;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DataJpaTest(properties = {
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
})
@Import({ProductoServicioImpl.class, InventarioServicioImpl.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ProductoCargaPersistenceTest {
    private static final AtomicLong NIT = new AtomicLong(900050000);
    private static final String TOKEN = "Bearer prueba";

    @Autowired ProductoServicio productos;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactionManager;
    @MockBean NotificacionStockMinimoService notificaciones;

    private AdministradorAccesoService acceso;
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
        acceso = mock(AdministradorAccesoService.class);
        administrador = new Administrador();
        when(acceso.obtenerAdministradorAutenticado(TOKEN)).thenReturn(administrador);
        var controlador = new AdministradorController(
                null, null, productos, null, null, null, acceso, null, null, null, null);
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

    private int cantidad(String consulta, long id) {
        return jdbc.queryForObject(consulta, Integer.class, id);
    }
}

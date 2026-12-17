package proyecto.controladores;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import proyecto.dto.SuperAdminConfigurarSuscripcionDTO;
import proyecto.dto.SuperAdminRegistrarPagoSuscripcionDTO;
import proyecto.entidades.Administrador;
import proyecto.entidades.Empresa;
import proyecto.entidades.Sede;
import proyecto.excepciones.GlobalExceptionHandler;
import proyecto.servicios.implementacion.MeseroCuentaService;
import proyecto.servicios.implementacion.SuperAdminSuscripcionServicioImpl;
import proyecto.servicios.implementacion.SuscripcionFeatureService;
import proyecto.utils.FiltroToken;
import proyecto.utils.JWTUtils;

import java.time.LocalDate;
import java.util.Map;

import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DataJpaTest(properties = {
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "jwt.secret=0123456789AB0123456789AB0123456789AB0123456789AB"
}, showSql = false)
@Import({SuperAdminSuscripcionController.class, SuperAdminSuscripcionServicioImpl.class,
        SuscripcionFeatureService.class, JWTUtils.class, FiltroToken.class})
@MockBean(MeseroCuentaService.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class VencimientoSuscripcionIntegrationTest {
    private static final String CORREO_SUPERADMIN = "suscripciones@example.test";
    private static final String CORREO_EMPRESA = "empresa@example.test";
    private static final String BASE = "/api/superadmin/suscripciones";

    @Autowired SuperAdminSuscripcionController controller;
    @Autowired SuperAdminSuscripcionServicioImpl servicio;
    @Autowired EntityManager entityManager;
    @Autowired TransactionTemplate transaction;
    @Autowired JWTUtils jwt;
    @Autowired FiltroToken filtro;

    @Test
    void guardaElMotivoYElAutorSinModificarLosPagos() throws Exception {
        long sedeId = transaction.execute(status -> crearSede());
        LocalDate hoy = LocalDate.now();
        servicio.configurarSuscripcion(new SuperAdminConfigurarSuscripcionDTO(
                sedeId, "PREMIUM", "MENSUAL", 100_000D, 1_000_000D, hoy, null, true));
        var pago = servicio.registrarPago(new SuperAdminRegistrarPagoSuscripcionDTO(
                sedeId, "MENSUAL", 100_000D, hoy, "Transferencia", "Pago registrado"), CORREO_SUPERADMIN);
        LocalDate fechaAnterior = pago.periodoHasta();
        LocalDate fechaVencida = hoy.minusDays(2);
        LocalDate fechaProrrogada = hoy.plusMonths(3);
        String rutaSede = BASE + "/sedes/" + sedeId;
        String rutaAjuste = rutaSede + "/vencimiento";
        String token = jwt.generarToken(CORREO_SUPERADMIN, Map.of("rol", "administrador", "esSuperAdmin", true));
        String otroToken = jwt.generarToken(CORREO_EMPRESA, Map.of("rol", "administrador", "esSuperAdmin", false));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(
                        Jackson2ObjectMapperBuilder.json().featuresToDisable(WRITE_DATES_AS_TIMESTAMPS).build()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(filtro)
                .build();

        mvc.perform(ajuste(rutaAjuste, otroToken, fechaVencida, "Corrección"))
                .andExpect(status().isForbidden());
        mvc.perform(ajuste(rutaAjuste, token, fechaVencida, "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.respuesta").value("El motivo del cambio es obligatorio."));
        mvc.perform(get(rutaSede).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.respuesta.fechaProximoVencimiento").value(fechaAnterior.toString()))
                .andExpect(jsonPath("$.respuesta.ajustesVencimiento").isEmpty());

        mvc.perform(ajuste(rutaAjuste, token, fechaVencida, "  Corrección de fecha acordada  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.respuesta.fechaProximoVencimiento").value(fechaVencida.toString()))
                .andExpect(jsonPath("$.respuesta.estadoServicio").value("VENCIDO"))
                .andExpect(jsonPath("$.respuesta.fechaUltimoPago").value(hoy.toString()));
        mvc.perform(ajuste(rutaAjuste, token, fechaVencida, "Reintento"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.respuesta.ajustesVencimiento.length()").value(1));
        mvc.perform(ajuste(rutaAjuste, token, fechaProrrogada, "Prórroga autorizada"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.respuesta.estadoServicio").value("ACTIVO"));

        mvc.perform(get(rutaSede).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.respuesta.ajustesVencimiento.length()").value(2))
                .andExpect(jsonPath("$.respuesta.ajustesVencimiento[0].fechaAnterior").value(fechaVencida.toString()))
                .andExpect(jsonPath("$.respuesta.ajustesVencimiento[0].fechaNueva").value(fechaProrrogada.toString()))
                .andExpect(jsonPath("$.respuesta.ajustesVencimiento[1].fechaAnterior").value(fechaAnterior.toString()))
                .andExpect(jsonPath("$.respuesta.ajustesVencimiento[1].motivo").value("Corrección de fecha acordada"))
                .andExpect(jsonPath("$.respuesta.ajustesVencimiento[1].registradoPor").value(CORREO_SUPERADMIN))
                .andExpect(jsonPath("$.respuesta.ajustesVencimiento[1].registradoEn").isString());
        mvc.perform(get(BASE + "/pagos").param("sedeId", Long.toString(sedeId)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.respuesta.length()").value(1))
                .andExpect(jsonPath("$.respuesta[0].periodoHasta").value(fechaAnterior.toString()))
                .andExpect(jsonPath("$.respuesta[0].observacion").value("Pago registrado"));
    }

    private MockHttpServletRequestBuilder ajuste(String ruta, String token, LocalDate fecha, String motivo) {
        return patch(ruta).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"fechaProximoVencimiento":"%s","motivo":"%s"}
                        """.formatted(fecha, motivo));
    }

    private long crearSede() {
        Empresa empresa = new Empresa();
        empresa.setNit(5544L);
        empresa.setNombre("Empresa de prueba");
        entityManager.persist(empresa);
        crearAdministrador(empresa, CORREO_SUPERADMIN, true);
        crearAdministrador(empresa, CORREO_EMPRESA, false);
        Sede sede = new Sede();
        sede.setEmpresa(empresa);
        sede.setUbicacion("Sede de prueba");
        entityManager.persist(sede);
        return sede.getId();
    }

    private void crearAdministrador(Empresa empresa, String correo, boolean superAdmin) {
        Administrador administrador = new Administrador();
        administrador.setEmpresa(empresa);
        administrador.setCorreo(correo);
        administrador.setPassword("prueba");
        administrador.setEsSuperAdmin(superAdmin);
        entityManager.persist(administrador);
    }
}

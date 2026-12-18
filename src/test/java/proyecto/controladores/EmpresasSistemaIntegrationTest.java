package proyecto.controladores;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import proyecto.entidades.Administrador;
import proyecto.entidades.Empresa;
import proyecto.entidades.Sede;
import proyecto.servicios.implementacion.AdministradorAccesoService;
import proyecto.servicios.implementacion.ConfiguracionCocinaSedeService;
import proyecto.servicios.implementacion.VentaAnulacionPinService;
import proyecto.servicios.interfaces.AdministradorServicio;
import proyecto.servicios.interfaces.InformeInventarioDiaService;
import proyecto.servicios.interfaces.ProductoServicio;
import proyecto.servicios.interfaces.VendedorServicio;
import proyecto.servicios.interfaces.VentaServicio;
import proyecto.utils.JWTUtils;

import java.util.Map;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DataJpaTest(properties = {
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "jwt.secret=0123456789AB0123456789AB0123456789AB0123456789AB"
}, showSql = false)
@Import({AdministradorController.class, AdministradorAccesoService.class, JWTUtils.class})
@MockBean({AdministradorServicio.class, ConfiguracionCocinaSedeService.class, ProductoServicio.class,
        VendedorServicio.class, InformeInventarioDiaService.class, VentaServicio.class,
        VentaAnulacionPinService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class EmpresasSistemaIntegrationTest {
    @Autowired AdministradorController controller;
    @Autowired EntityManager entityManager;
    @Autowired TransactionTemplate transaction;
    @Autowired JWTUtils jwt;

    @Test
    void listaEmpresasFueraDeLaTransaccionDePreparacion() throws Exception {
        transaction.executeWithoutResult(status -> {
            Empresa empresa = crearEmpresa(123L, "Empresa de prueba");
            crearEmpresa(456L, "Empresa sin sedes");
            crearAdministrador("sistema@example.test", empresa, true);
            crearAdministrador("empresa@example.test", empresa, false);

            Sede sede = new Sede();
            sede.setEmpresa(empresa);
            sede.setUbicacion("Sede de prueba");
            entityManager.persist(sede);
        });

        String token = jwt.generarToken("sistema@example.test", Map.of("rol", "administrador", "esSuperAdmin", true));
        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/api/administrador/sistema/empresas").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.respuesta.length()").value(2))
                .andExpect(jsonPath("$.respuesta[?(@.nit == 123)].nombre", contains("Empresa de prueba")))
                .andExpect(jsonPath("$.respuesta[?(@.nit == 123)].totalSedes", contains(1)))
                .andExpect(jsonPath("$.respuesta[?(@.nit == 123)].totalAdministradores", contains(1)))
                .andExpect(jsonPath("$.respuesta[?(@.nit == 456)].totalSedes", contains(0)));
    }

    private Empresa crearEmpresa(Long nit, String nombre) {
        Empresa empresa = new Empresa();
        empresa.setNit(nit);
        empresa.setNombre(nombre);
        entityManager.persist(empresa);
        return empresa;
    }

    private void crearAdministrador(String correo, Empresa empresa, boolean superAdmin) {
        Administrador administrador = new Administrador();
        administrador.setCorreo(correo);
        administrador.setPassword("prueba");
        administrador.setEmpresa(empresa);
        administrador.setEsSuperAdmin(superAdmin);
        entityManager.persist(administrador);
    }
}

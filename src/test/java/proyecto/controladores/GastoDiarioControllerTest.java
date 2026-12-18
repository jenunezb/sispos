package proyecto.controladores;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import proyecto.dto.GastoDiarioEditarDTO;
import proyecto.entidades.Administrador;
import proyecto.entidades.ModoPago;
import proyecto.entidades.Sede;
import proyecto.entidades.Vendedor;
import proyecto.excepciones.GlobalExceptionHandler;
import proyecto.servicios.implementacion.AdministradorAccesoService;
import proyecto.servicios.implementacion.MeseroCuentaService;
import proyecto.servicios.implementacion.SuscripcionFeatureService;
import proyecto.servicios.interfaces.GastoDiarioServicio;
import proyecto.servicios.interfaces.VendedorServicio;
import proyecto.utils.FiltroToken;
import proyecto.utils.JWTUtils;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GastoDiarioControllerTest {
    private static final String API = "/api/administrador/gastos";
    private static final String AUTH = "Bearer token";
    private static final String EDICION = """
            {"descripcion":"Transporte","valor":2500,"modoPago":"EFECTIVO","version":0}
            """;

    private final GastoDiarioServicio gastos = mock(GastoDiarioServicio.class);
    private final AdministradorAccesoService acceso = mock(AdministradorAccesoService.class);
    private final VendedorServicio vendedores = mock(VendedorServicio.class);
    private final JWTUtils jwt = mock(JWTUtils.class);
    private final Claims claims = Jwts.claims().setSubject("usuario@example.com");
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void configurar() {
        Jws<Claims> sesion = mock(Jws.class);
        when(sesion.getBody()).thenReturn(claims);
        when(jwt.parseJwt("token")).thenReturn(sesion);
        mvc = MockMvcBuilders.standaloneSetup(new GastoDiarioController(
                        gastos, acceso, mock(SuscripcionFeatureService.class), vendedores, jwt))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new FiltroToken(jwt, mock(MeseroCuentaService.class)))
                .build();
    }

    @Test
    void administradorPuedeEditarYEliminarConVersion() throws Exception {
        claims.put("rol", "administrador");
        Administrador admin = new Administrador();
        when(acceso.obtenerAdministradorAutenticado(AUTH)).thenReturn(admin);

        mvc.perform(put(API + "/7").header("Authorization", AUTH).param("sedeId", "2")
                        .contentType(MediaType.APPLICATION_JSON).content(EDICION))
                .andExpect(status().isOk());
        mvc.perform(delete(API + "/7").header("Authorization", AUTH).param("sedeId", "2").param("version", "1"))
                .andExpect(status().isNoContent());

        verify(gastos).editar(admin, 2L, 7L, new GastoDiarioEditarDTO("Transporte", 2500.0, ModoPago.EFECTIVO, 0L));
        verify(gastos).eliminar(admin, 2L, 7L, 1L);
    }

    @Test
    void vendedorPuedeRegistrarPeroNoEditarNiEliminar() throws Exception {
        claims.put("rol", "vendedor");
        mvc.perform(put(API + "/7").header("Authorization", AUTH).param("sedeId", "2")
                        .contentType(MediaType.APPLICATION_JSON).content(EDICION))
                .andExpect(status().isForbidden());
        mvc.perform(delete(API + "/7").header("Authorization", AUTH).param("sedeId", "2").param("version", "0"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(gastos);

        Vendedor vendedor = new Vendedor();
        Sede sede = new Sede();
        sede.setId(2L);
        vendedor.setSede(sede);
        when(vendedores.obtenerVendedorPorCorreo(claims.getSubject())).thenReturn(vendedor);
        mvc.perform(post(API).header("Authorization", AUTH).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {"sedeId":2,"descripcion":"Transporte","valor":2500,"modoPago":"EFECTIVO"}
                        """))
                .andExpect(status().isOk());
        verify(gastos).crear(eq(vendedor), any());
    }
}

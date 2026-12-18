package proyecto.utils;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.security.SignatureException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;
import proyecto.dto.MensajeDTO;
import proyecto.servicios.implementacion.MeseroCuentaService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
@RequiredArgsConstructor
public class FiltroToken extends OncePerRequestFilter {

    private final JWTUtils jwtUtils;
    private final MeseroCuentaService meseroCuentaService;
    public static final String ATRIBUTO_MESERO = "meseroAutenticado";

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {

        String origin = req.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            res.setHeader("Access-Control-Allow-Origin", origin);
            res.setHeader("Vary", "Origin");
        }
        res.setHeader("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS");
        res.setHeader("Access-Control-Allow-Headers", "Origin, Accept, Content-Type, Authorization");
        res.setHeader("Access-Control-Allow-Credentials", "true");

        if (req.getMethod().equals("OPTIONS")) {
            res.setStatus(HttpServletResponse.SC_OK);
            return;
        }

        String requestURI = req.getRequestURI();
        String token = getToken(req);
        String ruta = requestURI.substring(req.getContextPath().length());
        boolean rutaMesero = ruta.equals("/api/mesero") || ruta.startsWith("/api/mesero/");
        boolean tokenMesero = token != null && token.startsWith(JWTUtils.PREFIJO_MESERO);
        if (rutaMesero || tokenMesero) {
            if (!rutaMesero) {
                crearRespuestaError("No tienes permisos para acceder a este recurso",
                        HttpServletResponse.SC_FORBIDDEN, res);
                return;
            }
            if (!"POST".equals(req.getMethod()) || !"/api/mesero/login".equals(ruta)) {
                if (!tokenMesero) {
                    crearRespuestaError("Inicia sesión como mesero", HttpServletResponse.SC_UNAUTHORIZED, res);
                    return;
                }
                try {
                    req.setAttribute(ATRIBUTO_MESERO,
                            meseroCuentaService.obtenerMesero(jwtUtils.parsearTokenMesero(token)));
                } catch (JwtException | IllegalArgumentException | ResponseStatusException ex) {
                    crearRespuestaError("Vuelve a iniciar sesión", HttpServletResponse.SC_UNAUTHORIZED, res);
                    return;
                }
            }
            chain.doFilter(req, res);
            return;
        }
        boolean error = true;

        try {
            if (requestURI.startsWith("/api/vendedor") || requestURI.startsWith("/api/administrador")
                    || requestURI.startsWith("/api/superadmin")
                    || requestURI.startsWith("/api/produccion")
                    || requestURI.startsWith("/api/cocina")
                    || requestURI.startsWith("/api/clientes")
                    || requestURI.startsWith("/api/ventas")
                    || requestURI.startsWith("/api/sedes")
                    || requestURI.startsWith("/api/inventario")
                    || requestURI.startsWith("/api/inventarios")
                    || requestURI.startsWith("/api/complementos")) {
                if (token != null) {
                    Jws<Claims> jws = jwtUtils.parseJwt(token);
                    String rol = (String) jws.getBody().get("rol");
                    Boolean esSuperAdmin = jws.getBody().get("esSuperAdmin", Boolean.class);

                    boolean vendedorPuedeConsultarORegistrarGastos = ruta.equals("/api/administrador/gastos")
                            && ("GET".equals(req.getMethod()) || "POST".equals(req.getMethod()));
                    boolean vendedorPuedeUsarRecursosPremium = "vendedor".equals(rol)
                            && (vendedorPuedeConsultarORegistrarGastos || ruta.startsWith("/api/administrador/cajas"));

                    boolean noAutorizado =
                            ((requestURI.startsWith("/api/clientes") || requestURI.startsWith("/api/ventas"))
                                    && !"administrador".equals(rol) && !"vendedor".equals(rol) && !"produccion".equals(rol)) ||
                            (requestURI.startsWith("/api/vendedor") && !rol.equals("vendedor")) ||
                                    (requestURI.startsWith("/api/administrador") && !rol.equals("administrador") && !vendedorPuedeUsarRecursosPremium) ||
                                    (requestURI.startsWith("/api/superadmin") && (!rol.equals("administrador") || !Boolean.TRUE.equals(esSuperAdmin))) ||
                                    (requestURI.startsWith("/api/produccion") && !rol.equals("produccion"));
                    noAutorizado = noAutorizado
                            || (requestURI.startsWith("/api/cocina") && !rol.equals("cocina"))
                            || (rol.equals("cocina") && !requestURI.startsWith("/api/cocina"));

                    if (noAutorizado) {
                        crearRespuestaError("No tiene los permisos para acceder a este recurso",
                                HttpServletResponse.SC_FORBIDDEN, res);
                    } else {
                        error = false;
                    }

                } else {
                    crearRespuestaError("No hay un Token",
                            HttpServletResponse.SC_FORBIDDEN, res);
                }
            } else {
                error = false;
            }

        } catch (MalformedJwtException | SignatureException e) {
            crearRespuestaError("El token es incorrecto",
                    HttpServletResponse.SC_INTERNAL_SERVER_ERROR, res);
        } catch (ExpiredJwtException e) {
            crearRespuestaError("El token esta vencido",
                    HttpServletResponse.SC_INTERNAL_SERVER_ERROR, res);
        } catch (Exception e) {
            crearRespuestaError(e.getMessage(), HttpServletResponse.SC_INTERNAL_SERVER_ERROR, res);
        }

        if (!error) {
            chain.doFilter(req, res);
        }
    }

    private String getToken(HttpServletRequest req) {
        String header = req.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.replace("Bearer ", "");
        }
        return null;
    }

    private void crearRespuestaError(String mensaje, int codigoError, HttpServletResponse response) throws IOException {
        MensajeDTO<String> dto = new MensajeDTO<>(true, mensaje);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        response.setStatus(codigoError);
        response.getWriter().write(new ObjectMapper().writeValueAsString(dto));
        response.getWriter().flush();
        response.getWriter().close();
    }
}

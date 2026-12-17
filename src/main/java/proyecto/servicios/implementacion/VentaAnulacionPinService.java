package proyecto.servicios.implementacion;

import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import proyecto.dto.AdminPinValidacionResponseDTO;
import proyecto.entidades.Sede;
import proyecto.entidades.Venta;
import proyecto.entidades.Vendedor;
import proyecto.repositorios.SedeRepository;
import proyecto.repositorios.VendedorRepository;
import proyecto.repositorios.VentaRepository;
import proyecto.servicios.interfaces.VentaServicio;
import proyecto.utils.JWTUtils;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class VentaAnulacionPinService {

    private static final int MAX_INTENTOS = 5;
    private static final int BLOQUEO_MINUTOS = 15;

    private final SedeRepository sedeRepository;
    private final VentaRepository ventaRepository;
    private final VendedorRepository vendedorRepository;
    private final VentaServicio ventaServicio;
    private final JWTUtils jwtUtils;
    private final PasswordEncoder passwordEncoder;

    @Transactional
    public AdminPinValidacionResponseDTO anularVentaDeVendedor(String authorization, Long ventaId, String pin) {
        if (pin == null || !pin.matches("\\d{4}")) {
            return new AdminPinValidacionResponseDTO(false, "El PIN debe tener exactamente 4 digitos numericos");
        }

        Claims claims = jwtUtils.parseJwt(authorization.replace("Bearer ", "")).getBody();
        if (!"vendedor".equals(claims.get("rol", String.class))) {
            return new AdminPinValidacionResponseDTO(false, "Solo una cuenta de vendedor puede usar esta accion");
        }

        Vendedor vendedor = vendedorRepository.findByCorreo(claims.getSubject())
                .orElseThrow(() -> new IllegalArgumentException("Vendedor no encontrado"));
        Venta venta = ventaRepository.findById(ventaId)
                .orElseThrow(() -> new IllegalArgumentException("Venta no encontrada"));

        if (venta.getVendedor() == null || venta.getVendedor().getCodigo() != vendedor.getCodigo()) {
            return new AdminPinValidacionResponseDTO(false, "Solo puedes invalidar tus propias ventas");
        }
        if (venta.getSede() == null || vendedor.getSede() == null
                || !venta.getSede().getId().equals(vendedor.getSede().getId())) {
            return new AdminPinValidacionResponseDTO(false, "La venta no pertenece a tu sede actual");
        }
        if (Boolean.TRUE.equals(venta.getAnulado())) {
            return new AdminPinValidacionResponseDTO(false, "La venta ya se encuentra inválida");
        }

        Sede sede = sedeRepository.findByIdForUpdate(venta.getSede().getId())
                .orElseThrow(() -> new IllegalArgumentException("Sede no encontrada"));
        if (sede.getVentaAnulacionPinHash() == null || sede.getVentaAnulacionPinHash().isBlank()) {
            return new AdminPinValidacionResponseDTO(false, "El administrador aún no ha configurado el PIN de anulación");
        }

        LocalDateTime ahora = LocalDateTime.now();
        if (sede.getVentaAnulacionPinBloqueadoHasta() != null
                && sede.getVentaAnulacionPinBloqueadoHasta().isAfter(ahora)) {
            return new AdminPinValidacionResponseDTO(false, "PIN bloqueado temporalmente. Intenta más tarde");
        }

        if (!passwordEncoder.matches(pin, sede.getVentaAnulacionPinHash())) {
            int intentos = (sede.getVentaAnulacionPinIntentosFallidos() == null
                    ? 0 : sede.getVentaAnulacionPinIntentosFallidos()) + 1;
            sede.setVentaAnulacionPinIntentosFallidos(intentos);
            if (intentos >= MAX_INTENTOS) {
                sede.setVentaAnulacionPinIntentosFallidos(0);
                sede.setVentaAnulacionPinBloqueadoHasta(ahora.plusMinutes(BLOQUEO_MINUTOS));
                sedeRepository.save(sede);
                return new AdminPinValidacionResponseDTO(false, "Demasiados intentos. PIN bloqueado durante 15 minutos");
            }
            sedeRepository.save(sede);
            return new AdminPinValidacionResponseDTO(false, "PIN incorrecto");
        }

        sede.setVentaAnulacionPinIntentosFallidos(0);
        sede.setVentaAnulacionPinBloqueadoHasta(null);
        sedeRepository.save(sede);
        Long empresaNit = sede.getEmpresa() == null ? null : sede.getEmpresa().getNit();
        if (empresaNit == null) {
            throw new IllegalArgumentException("La sede no tiene una empresa asociada");
        }
        ventaServicio.cambiarEstadoVenta(ventaId, false, empresaNit);
        return new AdminPinValidacionResponseDTO(true, "La venta fue marcada como inválida");
    }

    @Transactional
    public void configurarPin(Long sedeId, String pinNuevo) {
        if (pinNuevo == null || !pinNuevo.matches("\\d{4}")) {
            throw new IllegalArgumentException("El PIN debe tener exactamente 4 digitos numericos");
        }
        Sede sede = sedeRepository.findByIdForUpdate(sedeId)
                .orElseThrow(() -> new IllegalArgumentException("Sede no encontrada"));
        sede.setVentaAnulacionPinHash(passwordEncoder.encode(pinNuevo));
        sede.setVentaAnulacionPinIntentosFallidos(0);
        sede.setVentaAnulacionPinBloqueadoHasta(null);
        sedeRepository.save(sede);
    }
}

package proyecto.servicios.implementacion;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import proyecto.dto.GastoDiarioCrearDTO;
import proyecto.dto.GastoDiarioEditarDTO;
import proyecto.dto.GastoDiarioResponseDTO;
import proyecto.entidades.Administrador;
import proyecto.entidades.CajaTurno;
import proyecto.entidades.CorreccionGastoDiario;
import proyecto.entidades.GastoDiario;
import proyecto.entidades.ModoPago;
import proyecto.entidades.Sede;
import proyecto.entidades.Vendedor;
import proyecto.repositorios.CajaTurnoRepository;
import proyecto.repositorios.CorreccionGastoDiarioRepository;
import proyecto.repositorios.GastoDiarioRepository;
import proyecto.repositorios.SedeRepository;
import proyecto.servicios.interfaces.CajaTurnoServicio;
import proyecto.servicios.interfaces.GastoDiarioServicio;
import proyecto.utils.FechaColombiaUtils;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class GastoDiarioServicioImpl implements GastoDiarioServicio {

    private final GastoDiarioRepository gastoDiarioRepository;
    private final SedeRepository sedeRepository;
    private final AdministradorAccesoService administradorAccesoService;
    private final SuscripcionFeatureService suscripcionFeatureService;
    private final CajaTurnoRepository cajaTurnoRepository;
    private final CajaTurnoServicio cajaTurnoServicio;
    private final CorreccionGastoDiarioRepository correccionGastoDiarioRepository;

    @Override
    public GastoDiarioResponseDTO crear(Administrador administrador, GastoDiarioCrearDTO dto) {
        Sede sede = sedeRepository.findById(dto.sedeId())
                .orElseThrow(() -> new RuntimeException("Sede no encontrada"));
        validarModoPago(dto.modoPago());

        GastoDiario gasto = new GastoDiario();
        gasto.setSede(sede);
        gasto.setAdministrador(administrador);
        gasto.setDescripcion(dto.descripcion().trim());
        gasto.setValor(dto.valor());
        gasto.setModoPago(dto.modoPago());
        gasto.setFecha(FechaColombiaUtils.ahora());

        return mapToResponse(gastoDiarioRepository.save(gasto));
    }

    @Override
    public GastoDiarioResponseDTO crear(Vendedor vendedor, GastoDiarioCrearDTO dto) {
        Sede sede = sedeRepository.findById(dto.sedeId())
                .orElseThrow(() -> new RuntimeException("Sede no encontrada"));
        validarModoPago(dto.modoPago());

        GastoDiario gasto = new GastoDiario();
        gasto.setSede(sede);
        gasto.setVendedor(vendedor);
        gasto.setDescripcion(dto.descripcion().trim());
        gasto.setValor(dto.valor());
        gasto.setModoPago(dto.modoPago());
        gasto.setFecha(FechaColombiaUtils.ahora());

        return mapToResponse(gastoDiarioRepository.save(gasto));
    }

    @Override
    @Transactional
    public GastoDiarioResponseDTO editar(Administrador administrador, Long sedeId, Long gastoId, GastoDiarioEditarDTO dto) {
        GastoDiario gasto = obtenerGastoEditable(administrador, sedeId, gastoId, dto.version());
        validarModoPago(dto.modoPago());
        if (!Double.isFinite(dto.valor()) || dto.valor() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El valor debe ser un número mayor a 0");
        }

        String descripcion = dto.descripcion().trim();
        if (gasto.getDescripcion().equals(descripcion)
                && gasto.getValor().equals(dto.valor()) && gasto.getModoPago() == dto.modoPago()) {
            return mapToResponse(gasto);
        }

        double efectivoAnterior = gasto.getModoPago() == ModoPago.EFECTIVO ? gasto.getValor() : 0.0;
        double efectivoNuevo = dto.modoPago() == ModoPago.EFECTIVO ? dto.valor() : 0.0;
        List<CajaTurno> turnos = efectivoAnterior != efectivoNuevo ? bloquearTurnosDelGasto(gasto) : List.of();
        var correccion = new CorreccionGastoDiario(gasto, administrador, CorreccionGastoDiario.Accion.EDICION);

        gasto.setDescripcion(descripcion);
        gasto.setValor(dto.valor());
        gasto.setModoPago(dto.modoPago());
        gastoDiarioRepository.flush();
        correccion.registrarEdicion(gasto);
        correccionGastoDiarioRepository.save(correccion);
        turnos.forEach(cajaTurnoServicio::actualizarResumenCerrado);

        return mapToResponse(gasto);
    }

    @Override
    @Transactional
    public void eliminar(Administrador administrador, Long sedeId, Long gastoId, long version) {
        GastoDiario gasto = obtenerGastoEditable(administrador, sedeId, gastoId, version);
        List<CajaTurno> turnos = gasto.getModoPago() == ModoPago.EFECTIVO ? bloquearTurnosDelGasto(gasto) : List.of();
        correccionGastoDiarioRepository.save(
                new CorreccionGastoDiario(gasto, administrador, CorreccionGastoDiario.Accion.ELIMINACION));
        gastoDiarioRepository.delete(gasto);
        gastoDiarioRepository.flush();
        turnos.forEach(cajaTurnoServicio::actualizarResumenCerrado);
    }

    private GastoDiario obtenerGastoEditable(Administrador admin, Long sedeId, Long gastoId, long version) {
        if (!administradorAccesoService.tieneAccesoASede(admin, sedeId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No tiene permisos para acceder a esta sede");
        }
        suscripcionFeatureService.validarGastosHabilitados(sedeId);
        GastoDiario gasto = gastoDiarioRepository.bloquearPorIdYSede(gastoId, sedeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró el gasto en esta sede"));
        if (gasto.getPagoCompra() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El gasto está vinculado a un pago de compra");
        }
        if (gasto.getVersion() != version) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Otra persona modificó el gasto. Vuelve a abrirlo para aplicar tu cambio");
        }
        return gasto;
    }

    private List<CajaTurno> bloquearTurnosDelGasto(GastoDiario gasto) {
        if (gasto.getCajaTurno() != null) {
            return cajaTurnoRepository.bloquearPorId(gasto.getCajaTurno().getId()).stream().toList();
        }
        return cajaTurnoRepository.bloquearTurnosPorSedeYFecha(gasto.getSede().getId(), gasto.getFecha());
    }

    @Override
    public List<GastoDiarioResponseDTO> listar(Long empresaNit, Long sedeId, LocalDateTime desde, LocalDateTime hasta) {
        return gastoDiarioRepository.listarPorEmpresaYSedeEntreFechas(empresaNit, sedeId, desde, hasta)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    private GastoDiarioResponseDTO mapToResponse(GastoDiario gasto) {
        String administradorNombre = nombreCompletoAdministrador(gasto.getAdministrador());
        String vendedorNombre = nombreCompletoVendedor(gasto.getVendedor());
        String registradoPorRol = gasto.getVendedor() != null ? "VENDEDOR" : "ADMINISTRADOR";

        return new GastoDiarioResponseDTO(
                gasto.getId(),
                gasto.getSede().getId(),
                gasto.getSede().getUbicacion(),
                gasto.getDescripcion(),
                gasto.getValor(),
                gasto.getModoPago(),
                gasto.getFecha(),
                gasto.getAdministrador() != null ? gasto.getAdministrador().getCodigo() : null,
                administradorNombre,
                gasto.getVendedor() != null ? gasto.getVendedor().getCodigo() : null,
                vendedorNombre,
                registradoPorRol,
                gasto.getPagoCompra() == null,
                gasto.getVersion()
        );
    }

    private String nombreCompletoAdministrador(Administrador administrador) {
        if (administrador == null) {
            return null;
        }
        String nombre = administrador.getNombre() != null ? administrador.getNombre().trim() : "";
        String apellido = administrador.getApellido() != null ? administrador.getApellido().trim() : "";
        String nombreCompleto = (nombre + " " + apellido).trim();
        return nombreCompleto.isBlank() ? null : nombreCompleto;
    }

    private String nombreCompletoVendedor(Vendedor vendedor) {
        if (vendedor == null) {
            return null;
        }
        String nombre = vendedor.getNombre() != null ? vendedor.getNombre().trim() : "";
        return nombre.isBlank() ? null : nombre;
    }

    private void validarModoPago(ModoPago modoPago) {
        if (modoPago == ModoPago.MIXTO) {
            throw new RuntimeException("El gasto diario no admite modo de pago mixto");
        }
    }
}

package proyecto.servicios.interfaces;

import proyecto.dto.CajaAperturaDTO;
import proyecto.dto.CajaCierreDTO;
import proyecto.dto.CajaTurnoResponseDTO;
import proyecto.entidades.Administrador;
import proyecto.entidades.CajaTurno;
import proyecto.entidades.Vendedor;

import java.time.LocalDateTime;
import java.util.List;

public interface CajaTurnoServicio {

    void actualizarResumenCerrado(CajaTurno caja);

    CajaTurnoResponseDTO abrirCaja(Administrador administrador, CajaAperturaDTO dto);

    CajaTurnoResponseDTO abrirCaja(Vendedor vendedor, CajaAperturaDTO dto);

    CajaTurnoResponseDTO cerrarCaja(Administrador administrador, Long cajaId, CajaCierreDTO dto);

    CajaTurnoResponseDTO cerrarCaja(Vendedor vendedor, Long cajaId, CajaCierreDTO dto);

    CajaTurnoResponseDTO obtenerCajaActual(Long sedeId);

    CajaTurnoResponseDTO obtenerPorId(Long cajaId);

    List<CajaTurnoResponseDTO> listar(Long empresaNit, Long sedeId, LocalDateTime desde, LocalDateTime hasta);
}

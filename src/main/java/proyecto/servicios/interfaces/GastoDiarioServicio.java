package proyecto.servicios.interfaces;

import proyecto.dto.GastoDiarioCrearDTO;
import proyecto.dto.GastoDiarioEditarDTO;
import proyecto.dto.GastoDiarioResponseDTO;
import proyecto.entidades.Administrador;
import proyecto.entidades.Vendedor;

import java.time.LocalDateTime;
import java.util.List;

public interface GastoDiarioServicio {

    GastoDiarioResponseDTO crear(Administrador administrador, GastoDiarioCrearDTO dto);

    GastoDiarioResponseDTO crear(Vendedor vendedor, GastoDiarioCrearDTO dto);

    GastoDiarioResponseDTO editar(Administrador administrador, Long sedeId, Long gastoId, GastoDiarioEditarDTO dto);

    void eliminar(Administrador administrador, Long sedeId, Long gastoId, long version);

    List<GastoDiarioResponseDTO> listar(Long empresaNit, Long sedeId, LocalDateTime desde, LocalDateTime hasta);
}

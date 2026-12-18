package proyecto.repositorios;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import proyecto.dto.ArticuloCompraDTO;
import proyecto.entidades.MateriaPrima;

import java.util.List;
import java.util.Optional;

public interface MateriaPrimaRepository extends JpaRepository<MateriaPrima, Long> {

    boolean existsByNombreIgnoreCase(String nombre);

    Optional<MateriaPrima> findByNombreIgnoreCase(String nombre);

    Optional<MateriaPrima> findByNombreIgnoreCaseAndEmpresaNit(String nombre, Long empresaNit);

    @Query("""
        select new proyecto.dto.ArticuloCompraDTO(m.codigo, m.nombre, m.unidadBase)
        from MateriaPrima m
        where m.empresa.nit = :empresaNit and m.activa = true and m.unidadBase is not null
          and locate(lower(:texto), lower(m.nombre)) > 0
          and (:catalogoEmpresa = true or exists (
            select 1 from CompraDetalle d where d.materiaPrima = m and d.compra.proveedor.id = :proveedorId
          ))
        order by lower(m.nombre), m.codigo
        """)
    List<ArticuloCompraDTO> buscarParaCompra(@Param("empresaNit") Long empresaNit,
        @Param("proveedorId") Long proveedorId, @Param("texto") String texto,
        @Param("catalogoEmpresa") boolean catalogoEmpresa, Pageable limite);
}

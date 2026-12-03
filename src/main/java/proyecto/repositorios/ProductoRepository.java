package proyecto.repositorios;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import proyecto.dto.ArticuloCompraDTO;
import proyecto.entidades.Producto;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductoRepository extends JpaRepository<Producto, Long> {

    Optional<Producto> findByEmpresaNitAndCodigoBarras(Long empresaNit, String codigoBarras);

    List<Producto> findByActivoTrueAndEmpresaNitOrderByCodigoAsc(Long empresaNit);

    Optional<Producto> findByCodigoAndEmpresaNit(Long codigo, Long empresaNit);

    @Query("""
        select new proyecto.dto.ArticuloCompraDTO(p.codigo, p.nombre, 'UNIDAD')
        from Producto p
        where p.empresa.nit = :empresaNit and p.activo = true and p.controlaStock = true
          and p.materiasPrimas is empty and locate(lower(:texto), lower(p.nombre)) > 0
          and (:catalogoEmpresa = true or exists (
            select 1 from CompraDetalle d where d.producto = p and d.compra.proveedor.id = :proveedorId
          ))
        order by lower(p.nombre), p.codigo
        """)
    List<ArticuloCompraDTO> buscarParaCompra(@Param("empresaNit") Long empresaNit,
        @Param("proveedorId") Long proveedorId, @Param("texto") String texto,
        @Param("catalogoEmpresa") boolean catalogoEmpresa, Pageable limite);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT p FROM Producto p WHERE p.codigo = :codigo")
    Optional<Producto> findByCodigoParaOperacionStock(@Param("codigo") Long codigo);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Producto p WHERE p.codigo = :codigo")
    Optional<Producto> findByCodigoForUpdate(@Param("codigo") Long codigo);

    @Query("""
        SELECT DISTINCT p
        FROM Producto p
        JOIN Inventario i ON i.producto = p
        JOIN i.sede s
        WHERE p.activo = true
          AND p.empresa.nit = :empresaNit
          AND s.id = :sedeId
          AND s.empresa.nit = :empresaNit
        ORDER BY p.codigo ASC
    """)
    List<Producto> findActivosByEmpresaNitAndSedeIdOrderByCodigoAsc(
            @Param("empresaNit") Long empresaNit,
            @Param("sedeId") Long sedeId
    );

}

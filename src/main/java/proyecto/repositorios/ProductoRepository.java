package proyecto.repositorios;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import proyecto.entidades.Producto;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductoRepository extends JpaRepository<Producto, Long> {

    Optional<Producto> findByEmpresaNitAndCodigoBarras(Long empresaNit, String codigoBarras);

    List<Producto> findByActivoTrueAndEmpresaNitOrderByCodigoAsc(Long empresaNit);

    Optional<Producto> findByCodigoAndEmpresaNit(Long codigo, Long empresaNit);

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

package proyecto.repositorios;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import proyecto.entidades.SuscripcionSede;

import java.util.List;
import java.util.Optional;

@Repository
public interface SuscripcionSedeRepository extends JpaRepository<SuscripcionSede, Long> {

    @EntityGraph(attributePaths = {"sede", "sede.empresa"})
    List<SuscripcionSede> findAll();

    @EntityGraph(attributePaths = {"sede", "sede.empresa", "pagos"})
    Optional<SuscripcionSede> findBySedeId(Long sedeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SuscripcionSede s WHERE s.sede.id = :sedeId")
    Optional<SuscripcionSede> buscarParaActualizar(@Param("sedeId") Long sedeId);

    @EntityGraph(attributePaths = {"sede", "sede.empresa"})
    List<SuscripcionSede> findBySedeEmpresaNit(Long empresaNit);
}

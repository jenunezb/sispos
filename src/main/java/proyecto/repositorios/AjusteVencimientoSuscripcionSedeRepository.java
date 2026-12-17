package proyecto.repositorios;

import org.springframework.data.jpa.repository.JpaRepository;
import proyecto.entidades.AjusteVencimientoSuscripcionSede;

import java.util.List;

public interface AjusteVencimientoSuscripcionSedeRepository extends JpaRepository<AjusteVencimientoSuscripcionSede, Long> {
    List<AjusteVencimientoSuscripcionSede> findBySuscripcionIdOrderByRegistradoEnDescIdDesc(Long suscripcionId);
}

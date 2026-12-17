package proyecto.entidades;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "ajuste_vencimiento_suscripcion_sede")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AjusteVencimientoSuscripcionSede {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "suscripcion_id", nullable = false)
    private SuscripcionSede suscripcion;

    @Column(name = "fecha_anterior")
    private LocalDate fechaAnterior;

    @Column(name = "fecha_nueva", nullable = false)
    private LocalDate fechaNueva;

    @Column(nullable = false, length = 500)
    private String motivo;

    @Column(name = "registrado_por", nullable = false)
    private String registradoPor;

    @Column(name = "registrado_en", nullable = false)
    private Instant registradoEn;

    public AjusteVencimientoSuscripcionSede(SuscripcionSede suscripcion, LocalDate fechaNueva,
                                          String motivo, String registradoPor) {
        this.suscripcion = suscripcion;
        this.fechaAnterior = suscripcion.getFechaProximoVencimiento();
        this.fechaNueva = fechaNueva;
        this.motivo = motivo;
        this.registradoPor = registradoPor;
        this.registradoEn = Instant.now();
    }
}

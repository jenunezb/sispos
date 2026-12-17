package proyecto.entidades;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import proyecto.utils.FechaColombiaUtils;

import java.time.LocalDateTime;

@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "correccion_gasto_diario")
public class CorreccionGastoDiario {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long gastoId;
    @Column(nullable = false)
    private Long sedeId;
    @Column(nullable = false)
    private Integer administradorId;
    private Integer administradorRegistroId;
    private Integer vendedorRegistroId;
    @Column(nullable = false)
    private LocalDateTime fechaGasto;
    @Column(nullable = false)
    private LocalDateTime fechaCorreccion;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Accion accion;

    @Column(nullable = false)
    private String descripcionAnterior;
    @Column(nullable = false)
    private Double valorAnterior;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ModoPago modoPagoAnterior;

    private String descripcionNueva;
    private Double valorNuevo;
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ModoPago modoPagoNuevo;

    public CorreccionGastoDiario(GastoDiario gasto, Administrador administrador, Accion accion) {
        gastoId = gasto.getId();
        sedeId = gasto.getSede().getId();
        administradorId = administrador.getCodigo();
        administradorRegistroId = gasto.getAdministrador() != null ? gasto.getAdministrador().getCodigo() : null;
        vendedorRegistroId = gasto.getVendedor() != null ? gasto.getVendedor().getCodigo() : null;
        fechaGasto = gasto.getFecha();
        fechaCorreccion = FechaColombiaUtils.ahora();
        this.accion = accion;
        descripcionAnterior = gasto.getDescripcion();
        valorAnterior = gasto.getValor();
        modoPagoAnterior = gasto.getModoPago();
    }

    public void registrarEdicion(GastoDiario gasto) {
        descripcionNueva = gasto.getDescripcion();
        valorNuevo = gasto.getValor();
        modoPagoNuevo = gasto.getModoPago();
    }

    public enum Accion {
        EDICION, ELIMINACION
    }
}

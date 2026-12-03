package proyecto.entidades;

import jakarta.persistence.*;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.*;
import org.hibernate.annotations.DynamicUpdate;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Getter @Setter @NoArgsConstructor @ToString
@Entity
@DynamicUpdate
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_producto_empresa_codigo_barras", columnNames = {"empresa_id", "codigo_barras"}))
public class Producto implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long codigo;

    @Column(nullable = false, length = 100)
    private String nombre;

    @Column(length = 255)
    private String descripcion;

    @PositiveOrZero
    private Double precioProduccion;

    @Column(name = "costo_compra_promedio", precision = 19, scale = 4)
    private java.math.BigDecimal costoCompraPromedio;

    @Column(nullable = false)
    private Double precioVenta;

    @Column(length = 50)
    private String categoria;

    @Column(name = "codigo_barras", length = 100)
    private String codigoBarras;

    @Column(name = "codigo_estandar_fiscal", length = 50)
    private String codigoEstandarFiscal;

    @Column(name = "unidad_medida_dian", length = 10)
    private String unidadMedidaDian;

    @Column(name = "tributo_codigo", length = 10)
    private String tributoCodigo;

    @Column(name = "tarifa_iva", precision = 9, scale = 6)
    private BigDecimal tarifaIva;

    @Column(name = "tarifa_inc", precision = 9, scale = 6)
    private BigDecimal tarifaInc;

    @Column(name = "tarifa_ica", precision = 9, scale = 6)
    private BigDecimal tarifaIca;

    @Column(name = "precio_incluye_impuestos")
    private Boolean precioIncluyeImpuestos;

    @Column(nullable = false)
    private Boolean estado = true;

    private Boolean activo = true;

    @Column(name = "controla_stock", nullable = false)
    private boolean controlaStock = true;

    @Column(name = "complementos_habilitados", nullable = false)
    private Boolean complementosHabilitados = false;

    @Column(name = "complementos_gratis", nullable = false)
    private Integer complementosGratis = 0;

    @ManyToOne
    @JoinColumn(name = "empresa_id")
    private Empresa empresa;

    @OneToMany(mappedBy = "producto", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ProductoMateriaPrima> materiasPrimas = new ArrayList<>();

}

package proyecto.servicios.implementacion;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import proyecto.dto.CajaCierreDTO;
import proyecto.dto.CompraDTO;
import proyecto.dto.GastoDiarioCrearDTO;
import proyecto.dto.PagoCompraDTO;
import proyecto.entidades.Administrador;
import proyecto.entidades.CajaTurno;
import proyecto.entidades.Empresa;
import proyecto.entidades.EstadoCaja;
import proyecto.entidades.ModoPago;
import proyecto.entidades.Producto;
import proyecto.entidades.Proveedor;
import proyecto.entidades.Sede;
import proyecto.entidades.Vendedor;
import proyecto.servicios.interfaces.BalanceServicio;
import proyecto.servicios.interfaces.CajaTurnoServicio;
import proyecto.servicios.interfaces.GastoDiarioServicio;
import proyecto.servicios.interfaces.VendedorServicio;
import proyecto.utils.FechaColombiaUtils;
import proyecto.utils.JWTUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest(properties = {
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
})
@Import({CompraService.class, CajaTurnoServicioImpl.class, GastoDiarioServicioImpl.class,
        VendedorServicioImpl.class, BalanceServicioImpl.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CompraCajaPersistenceTest {
    private static final AtomicLong NIT = new AtomicLong(900060000);
    private static final String ADMIN = "Bearer admin";
    private static final String VENDEDOR = "Bearer vendedor";

    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired CompraService compras;
    @Autowired CajaTurnoServicio cajas;
    @Autowired GastoDiarioServicio gastos;
    @Autowired VendedorServicio vendedores;
    @Autowired BalanceServicio balances;
    @MockBean JWTUtils jwt;
    @MockBean AdministradorAccesoService acceso;
    @MockBean SuscripcionFeatureService suscripcion;

    private Empresa empresa;
    private Sede sede;
    private Sede otraSede;
    private Administrador admin;
    private Vendedor vendedor;
    private Producto producto;
    private Proveedor proveedor;
    private CajaTurno caja;

    @BeforeEach
    void preparar() {
        long nit = NIT.incrementAndGet();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            empresa = new Empresa();
            empresa.setNit(nit);
            empresa.setNombre("Empresa de prueba");
            em.persist(empresa);

            sede = new Sede();
            sede.setEmpresa(empresa);
            em.persist(sede);
            otraSede = new Sede();
            otraSede.setEmpresa(empresa);
            em.persist(otraSede);

            admin = new Administrador();
            admin.setCorreo("admin" + nit + "@example.com");
            admin.setPassword("prueba");
            admin.setEmpresa(empresa);
            em.persist(admin);
            vendedor = new Vendedor();
            vendedor.setCorreo("vendedor" + nit + "@example.com");
            vendedor.setPassword("prueba");
            vendedor.setCedula("123456");
            vendedor.setNombre("Vendedor de prueba");
            vendedor.setTelefono("3005550101");
            vendedor.setSede(sede);
            vendedor.setEmpresa(empresa);
            em.persist(vendedor);

            proveedor = new Proveedor();
            proveedor.setNombre("Proveedor de prueba");
            proveedor.setEmpresa(empresa);
            em.persist(proveedor);
            producto = new Producto();
            producto.setNombre("Producto de prueba");
            producto.setPrecioVenta(60000.0);
            producto.setEmpresa(empresa);
            em.persist(producto);

            caja = new CajaTurno();
            caja.setSede(sede);
            caja.setEstado(EstadoCaja.ABIERTA);
            caja.setFechaApertura(FechaColombiaUtils.ahora().minusHours(2));
            caja.setBaseInicial(200000.0);
            em.persist(caja);
        });
        registrarToken("admin", "administrador", admin.getCorreo());
        registrarToken("vendedor", "vendedor", vendedor.getCorreo());
        when(acceso.obtenerAdministradorAutenticado(ADMIN)).thenReturn(admin);
        when(suscripcion.tieneGastosHabilitados(sede.getId())).thenReturn(true);
        when(suscripcion.tieneCajaHabilitada(sede.getId())).thenReturn(true);
    }

    @Test
    void pagoInicialDesdeCajaSeIncluyeEnHistorialBalanceYCierre() {
        gastos.crear(vendedor, new GastoDiarioCrearDTO(sede.getId(), "Transporte", 5000.0, ModoPago.EFECTIVO));

        var compra = compras.recibir(VENDEDOR, compra("A-100", "EFECTIVO", 50000, true));
        assertEquals("PAGADA", compra.get("estado"));
        assertEquals(1, cantidad("SELECT count(*) FROM inventario WHERE sede_id = ? AND stock_actual = 1"));
        assertEquals(1, cantidad("SELECT count(*) FROM gasto_diario WHERE sede_id = ? AND pago_compra_id IS NOT NULL"));

        var historial = gastos.listar(empresa.getNit(), sede.getId(), caja.getFechaApertura(), FechaColombiaUtils.ahora());
        assertEquals(2, historial.size());
        assertEquals("Pago a proveedor · Factura A-100", historial.get(0).descripcion());
        assertEquals(vendedor.getCodigo(), historial.get(0).vendedorId());
        assertEquals(50000.0, historial.get(0).valor());
        assertTrue(gastos.listar(empresa.getNit(), otraSede.getId(), caja.getFechaApertura(),
                FechaColombiaUtils.ahora()).isEmpty());

        assertEquals(-55000.0, vendedores.balanceTurnoActual(vendedor.getCorreo()).cajaEsperada());
        var balance = balances.balanceDelDia(empresa.getNit());
        assertEquals(55000.0, balance.totalGastos());
        assertEquals(-5000.0, balance.utilidadNeta());

        var resumen = cajas.obtenerCajaActual(sede.getId()).resumen();
        assertEquals(55000.0, resumen.gastosEfectivo());
        assertEquals(145000.0, resumen.efectivoEsperado());
        var cierre = cajas.cerrarCaja(vendedor, caja.getId(), new CajaCierreDTO(145000.0, null));
        assertEquals(0.0, cierre.resumen().diferencia());
        assertEquals(145000.0, cajas.obtenerPorId(caja.getId()).resumen().efectivoEsperado());
    }

    @Test
    void pagoEnEfectivoDelAdministradorFueraDeCajaYTransferenciaConservanElTurno() {
        var efectivo = compras.recibir(ADMIN, compra("A-101", "EFECTIVO", 50000, false));
        var transferencia = compras.recibir(ADMIN, compra("A-102", "TRANSFERENCIA", 50000, null));

        assertEquals("PAGADA", efectivo.get("estado"));
        assertEquals("PAGADA", transferencia.get("estado"));
        assertEquals(0, cantidad("SELECT count(*) FROM gasto_diario WHERE sede_id = ?"));
        assertEquals(200000.0, cajas.obtenerCajaActual(sede.getId()).resumen().efectivoEsperado());
    }

    @Test
    void abonoMixtoDescuentaSoloEfectivoDeCajaYActualizaSaldoCompleto() {
        var compra = compras.recibir(ADMIN, compra("A-103", null, 0, null));
        long compraId = (Long) compra.get("id");
        LocalDate hoy = FechaColombiaUtils.hoy();
        assertThrows(IllegalArgumentException.class, () -> compras.abonar(ADMIN, compraId,
                new PagoCompraDTO(BigDecimal.valueOf(30000), "MIXTO", hoy.minusDays(1), null,
                        true, BigDecimal.valueOf(12000))));

        var abonada = compras.abonar(ADMIN, compraId,
                new PagoCompraDTO(BigDecimal.valueOf(30000), "MIXTO", hoy, null, true, BigDecimal.valueOf(12000)));
        assertEquals(new BigDecimal("20000.00"), abonada.get("saldo"));
        assertEquals(12000.0, cajas.obtenerCajaActual(sede.getId()).resumen().gastosEfectivo());
        assertEquals(188000.0, cajas.obtenerCajaActual(sede.getId()).resumen().efectivoEsperado());
        assertEquals(1, cantidad("SELECT count(*) FROM gasto_diario WHERE sede_id = ? AND pago_compra_id IS NOT NULL"));
    }

    @Test
    void cajaCerradaRechazaLaSalidaSinCrearCompraNiCambiarInventario() {
        cajas.cerrarCaja(admin, caja.getId(), new CajaCierreDTO(200000.0, null));

        var error = assertThrows(IllegalArgumentException.class,
                () -> compras.recibir(ADMIN, compra("A-104", "EFECTIVO", 50000, true)));
        assertTrue(error.getMessage().contains("Abre la caja"));
        assertEquals(0, cantidad("SELECT count(*) FROM compra WHERE sede_id = ?"));
        assertEquals(0, cantidad("SELECT count(*) FROM inventario WHERE sede_id = ?"));
        assertEquals(0, cantidad("SELECT count(*) FROM gasto_diario WHERE sede_id = ?"));
        assertEquals(200000.0, cajas.obtenerPorId(caja.getId()).resumen().efectivoEsperado());
    }

    private CompraDTO compra(String factura, String modo, int pago, Boolean desdeCaja) {
        var linea = new CompraDTO.Linea("PRODUCTO", null, producto.getCodigo(), BigDecimal.ONE,
                BigDecimal.valueOf(50000), "UNIDAD", "Unidad", BigDecimal.ONE);
        LocalDate hoy = FechaColombiaUtils.hoy();
        return new CompraDTO(sede.getId(), proveedor.getId(), factura, hoy,
                pago == 0 ? "CREDITO" : "CONTADO", modo, pago == 0 ? hoy.plusDays(7) : null,
                BigDecimal.valueOf(pago), null, null, List.of(linea), desdeCaja, null);
    }

    @SuppressWarnings("unchecked")
    private void registrarToken(String token, String rol, String correo) {
        Jws<Claims> sesion = mock(Jws.class);
        Claims claims = Jwts.claims().setSubject(correo);
        claims.put("rol", rol);
        when(sesion.getBody()).thenReturn(claims);
        when(jwt.parseJwt(token)).thenReturn(sesion);
    }

    private int cantidad(String consulta) {
        return jdbc.queryForObject(consulta, Integer.class, sede.getId());
    }
}

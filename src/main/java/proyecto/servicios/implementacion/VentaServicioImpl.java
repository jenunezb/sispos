package proyecto.servicios.implementacion;

import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import proyecto.dto.DetalleVentaDTO;
import proyecto.dto.DetalleVentaResponseDTO;
import proyecto.dto.VentaRecuestDTO;
import proyecto.dto.VentaResponseDTO;
import proyecto.dto.ClienteDTO;
import proyecto.entidades.*;
import proyecto.repositorios.*;
import proyecto.servicios.interfaces.VentaServicio;
import proyecto.servicios.interfaces.MesaEstadoServicio;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class VentaServicioImpl implements VentaServicio {

    private final VentaRepository ventaRepository;
    private final ProductoRepository productoRepository;
    private final VendedorRepository vendedorRepository;
    private final SedeRepository sedeRepository;
    private final MateriaPrimaSedeRepository materiaPrimaSedeRepository;
    private final MovimientoInventarioRepository movimientoInventarioRepository;
    private final InventarioRepository inventarioRepository;
    private final AdministradorRepository administradorRepository;
    private final ClienteRepository clienteRepository;
    private final PrecioClienteProductoRepository precioClienteProductoRepository;
    private final InventarioProduccionRepository inventarioProduccionRepository;
    private final MovimientoProduccionRepository movimientoProduccionRepository;
    private final NotificacionStockMinimoService notificacionStockMinimoService;
    private final MesaEstadoServicio mesaEstadoServicio;
    private final MesaEstadoRepository mesaEstadoRepository;
    private final ProductoComplementoRepository productoComplementoRepository;

    @Override
    @Transactional(timeout = 20)
    public Venta crearVenta(VentaRecuestDTO dto) {
        return crearVentaInterna(dto, false, null);
    }

    @Override
    @Transactional(timeout = 20)
    public Venta crearVentaAutenticada(VentaRecuestDTO dto, String rol) {
        if (!"administrador".equals(rol) && !"vendedor".equals(rol)) {
            throw new IllegalArgumentException("Rol no autorizado para crear la venta");
        }
        return crearVentaInterna(dto, false, rol);
    }

    @Override
    @Transactional(timeout = 20)
    public Venta crearVentaProduccion(String correoProduccion, VentaRecuestDTO dto) {
        VentaRecuestDTO dtoConCorreo = new VentaRecuestDTO(
                correoProduccion,
                dto.sedeId(),
                dto.clienteId(),
                dto.detalles(),
                dto.modoPago(),
                dto.montoRecibido(),
                dto.montoEfectivo(),
                dto.montoTransferencia(),
                dto.mesaId(),
                dto.esDomicilio(),
                dto.direccionDomicilio(),
                dto.costoDomicilio(),
                dto.nombreRecibeDomicilio(),
                dto.celularRecibeDomicilio()
        );
        return crearVentaInterna(dtoConCorreo, true, "produccion");
    }

    private Venta crearVentaInterna(VentaRecuestDTO dto, boolean exigirPerfilProduccion, String rol) {

        if (dto.detalles() == null || dto.detalles().isEmpty()) {
            throw new RuntimeException("La venta debe contener al menos un detalle");
        }

        String correo = dto.correo() == null ? "" : dto.correo().trim();
        Optional<Vendedor> vendedorOpt = "administrador".equals(rol) ? Optional.empty()
                : vendedorRepository.findByCorreoIgnoreCase(correo);
        Optional<Administrador> adminOpt = rol != null && !"administrador".equals(rol) ? Optional.empty()
                : administradorRepository.findByCorreoIgnoreCase(correo);

        Vendedor vendedor = null;
        Administrador administrador = null;

        if (exigirPerfilProduccion) {
            vendedor = vendedorOpt
                    .orElseThrow(() -> new RuntimeException("Usuario de produccion no autorizado"));

            if (vendedor.getTipoPerfil() != TipoPerfilVendedor.PRODUCCION) {
                throw new RuntimeException("Solo el perfil de produccion puede usar este recurso");
            }
        } else {
            // En flujo general priorizamos administrador para evitar clasificar su venta como produccion
            // cuando hay correos duplicados entre tablas de usuarios heredadas.
            if (adminOpt.isPresent()) {
                administrador = adminOpt.get();
            } else if (vendedorOpt.isPresent()) {
                vendedor = vendedorOpt.get();
            } else {
                throw new RuntimeException("Usuario no autorizado");
            }
        }

        Sede sede;
        if (esVendedorProduccion(vendedor)) {
            Sede sedeProduccion = obtenerSedeDesdeVendedor(vendedor);
            sede = sedeRepository.findByIdForUpdate(sedeProduccion.getId())
                    .orElseThrow(() -> new RuntimeException("Sede no encontrada"));
        } else {
            if (dto.sedeId() == null) {
                throw new RuntimeException("Sede no encontrada");
            }
            sede = sedeRepository.findByIdForUpdate(dto.sedeId())
                    .orElseThrow(() -> new RuntimeException("Sede no encontrada"));
        }

        Cliente cliente = null;
        if (dto.clienteId() != null) {
            if (sede.getEmpresa() == null) {
                throw new IllegalArgumentException("La sede de la venta no tiene empresa asociada");
            }
            cliente = clienteRepository.findByIdAndEmpresaNit(dto.clienteId(), sede.getEmpresa().getNit())
                    .filter(Cliente::getActivo)
                    .orElseThrow(() -> new RuntimeException("Cliente no encontrado, inactivo o no pertenece a la empresa de la venta"));
        }

        if (esVendedorProduccion(vendedor) && cliente != null) {
            Empresa empresaProduccion = obtenerEmpresaVendedor(vendedor);
            if (cliente.getEmpresa() == null || !empresaProduccion.getNit().equals(cliente.getEmpresa().getNit())) {
                throw new RuntimeException("El cliente no pertenece a la empresa del perfil produccion");
            }
        }

        Venta venta = new Venta();
        venta.setFecha(ZonedDateTime.now(ZoneId.of("America/Bogota")).toLocalDateTime());
        venta.setVendedor(vendedor);
        venta.setAdministrador(administrador);
        venta.setSede(sede);
        venta.setNumeroConsecutivo(siguienteConsecutivoPorSede(sede.getId()));
        venta.setCliente(cliente);
        ModoPago modoPago = dto.modoPago() != null ? dto.modoPago() : ModoPago.EFECTIVO;
        venta.setModoPago(modoPago);

        double total = 0;
        List<DetalleVenta> detalles = new ArrayList<>();

        boolean ventaProduccion = esVendedorProduccion(vendedor);

        for (DetalleVentaDTO d : dto.detalles()) {

            if (d.cantidad() == null || d.cantidad() <= 0) {
                throw new RuntimeException("La cantidad del detalle debe ser mayor a cero");
            }

            DetalleVenta detalle = new DetalleVenta();
            detalle.setCantidad(d.cantidad());
            detalle.setVenta(venta);

            if (d.productoId() != null) {

                Producto producto = productoRepository.findByCodigoParaOperacionStock(d.productoId())
                        .orElseThrow(() -> new RuntimeException("Producto no existe"));

                detalle.setControloStockAlVender(producto.isControlaStock());
                if (ventaProduccion) {
                    if (!producto.isControlaStock()) {
                        throw new IllegalArgumentException("El producto no administra inventario de producción");
                    }
                    descontarInventarioProduccion(producto, sede, d.cantidad(), vendedor, cliente);
                } else if (producto.isControlaStock()) {
                    procesarDescuentoInventarioGeneral(producto, sede, d.cantidad());
                } else if (!Boolean.TRUE.equals(producto.getActivo())
                        || inventarioRepository.findVisibleByProductoCodigoAndSedeId(producto.getCodigo(), sede.getId()).isEmpty()) {
                    throw new IllegalArgumentException("El producto no está disponible en la sede");
                }

                Double precioUnitario = producto.getPrecioVenta();
                if (cliente != null) {
                    Optional<PrecioClienteProducto> precioCliente = precioClienteProductoRepository
                            .findByClienteIdAndProductoCodigo(cliente.getId(), producto.getCodigo());
                    if (precioCliente.isPresent() && Boolean.TRUE.equals(precioCliente.get().getActivo())) {
                        precioUnitario = precioCliente.get().getPrecioVenta();
                    }
                }

                detalle.setProducto(producto);
                detalle.setPrecioUnitario(precioUnitario);
                double subtotalComplementos = procesarComplementos(d, producto, sede, detalle);
                detalle.setSubtotal((precioUnitario * d.cantidad()) + subtotalComplementos);
            }

            else {
                if (ventaProduccion) {
                    throw new RuntimeException("Produccion solo puede despachar productos del catalogo");
                }

                if (d.nombreLibre() == null || d.precioUnitario() == null) {
                    throw new RuntimeException("Producto rapido invalido");
                }

                detalle.setNombreLibre(d.nombreLibre());
                detalle.setPrecioUnitario(d.precioUnitario());
                detalle.setSubtotal(d.precioUnitario() * d.cantidad());
            }

            detalles.add(detalle);
            total += detalle.getSubtotal();
        }

        MesaEstado mesaOrigen = dto.mesaId() == null ? null : mesaEstadoRepository
                .findDetalleBySedeIdAndMesaReferenciaId(sede.getId(), dto.mesaId())
                .orElse(null);
        boolean esDomicilio = Boolean.TRUE.equals(dto.esDomicilio())
                || textoPresente(dto.direccionDomicilio())
                || (dto.costoDomicilio() != null && dto.costoDomicilio() > 0)
                || (mesaOrigen != null && "DOMICILIO".equalsIgnoreCase(mesaOrigen.getTipo()));
        String direccionDomicilio = primerTexto(dto.direccionDomicilio(),
                mesaOrigen != null ? mesaOrigen.getDomicilioDireccion() : null);
        Double costoInformado = dto.costoDomicilio() != null
                ? dto.costoDomicilio()
                : mesaOrigen != null ? mesaOrigen.getDomicilioCosto() : null;
        double costoDomicilio = esDomicilio && costoInformado != null ? costoInformado : 0.0;
        if (costoDomicilio < 0) {
            throw new RuntimeException("El costo del domicilio no puede ser negativo");
        }
        if (esDomicilio && !textoPresente(direccionDomicilio)) {
            throw new RuntimeException("La direccion del domicilio es obligatoria");
        }

        venta.setEsDomicilio(esDomicilio);
        venta.setDireccionDomicilio(esDomicilio ? direccionDomicilio : null);
        venta.setCostoDomicilio(costoDomicilio);
        venta.setNombreRecibeDomicilio(esDomicilio ? primerTexto(dto.nombreRecibeDomicilio(),
                mesaOrigen != null ? mesaOrigen.getDomicilioNombreRecibe() : null) : null);
        venta.setCelularRecibeDomicilio(esDomicilio ? primerTexto(dto.celularRecibeDomicilio(),
                mesaOrigen != null ? mesaOrigen.getDomicilioCelularRecibe() : null) : null);
        venta.setDetalles(detalles);
        venta.setTotal(total);
        aplicarMontosPago(venta, dto, total, costoDomicilio);

        Venta ventaGuardada = ventaRepository.save(venta);
        mesaEstadoServicio.liberarMesaPorVenta(sede.getId(), dto.mesaId());
        return ventaGuardada;
    }

    private void procesarDescuentoInventarioGeneral(Producto producto, Sede sede, Integer cantidad) {
        if (!producto.getMateriasPrimas().isEmpty()) {

            for (ProductoMateriaPrima pmp : producto.getMateriasPrimas()) {

                MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                        .findByMateriaPrimaCodigoAndSedeId(
                                pmp.getMateriaPrima().getCodigo(),
                                sede.getId())
                        .orElseThrow(() -> new RuntimeException(
                                "No hay " + pmp.getMateriaPrima().getNombre() + " en esta sede"
                        ));

                double mlNecesarios = pmp.getMlConsumidos() * cantidad;

                if (mpSede.getCantidadActualMl() < mlNecesarios) {
                    throw new RuntimeException(
                            "Materia prima insuficiente: " + pmp.getMateriaPrima().getNombre()
                    );
                }

                mpSede.consumirVenta(mlNecesarios, producto);
                materiaPrimaSedeRepository.save(mpSede);
            }

            inventarioRepository.findVisibleByProductoCodigoAndSedeId(producto.getCodigo(), sede.getId())
                    .ifPresent(inventario -> notificacionStockMinimoService.evaluarYNotificar(
                            inventario,
                            calcularStockDisponibleDesdeMateriaPrima(producto, sede)
                    ));

        } else {

            Inventario inventario = inventarioRepository
                    .findVisibleByProductoCodigoAndSedeId(producto.getCodigo(), sede.getId())
                    .orElseThrow(() -> new RuntimeException(
                            "No hay inventario para " + producto.getNombre()
                    ));

            if (inventario.getStockActual() < cantidad) {
                throw new RuntimeException(
                        "Stock insuficiente para " + producto.getNombre()
                );
            }

            inventario.cambiarStock(inventario.getStockActual() - cantidad,
                    String.valueOf(producto.getNombre()).toLowerCase(java.util.Locale.ROOT).contains("combo") ? "VENTA_COMBO" : "VENTA_UNITARIA",
                    producto.getNombre());
            inventarioRepository.save(inventario);
            notificacionStockMinimoService.evaluarYNotificar(inventario, inventario.getStockActual());
        }

        MovimientoInventario movimiento = new MovimientoInventario();
        movimiento.setProducto(producto);
        movimiento.setSede(sede);
        movimiento.setTipo(TipoMovimiento.SALIDA);
        movimiento.setCantidad(cantidad);
        movimiento.setObservacion("Venta de producto");
        movimiento.setFecha(
                ZonedDateTime.now(ZoneId.of("America/Bogota"))
                        .toLocalDateTime()
        );

        movimientoInventarioRepository.save(movimiento);
    }

    private void descontarInventarioProduccion(
            Producto producto,
            Sede sede,
            Integer cantidad,
            Vendedor vendedor,
            Cliente cliente
    ) {
        InventarioProduccion inventario = inventarioProduccionRepository
                .findByProductoCodigoAndSedeId(producto.getCodigo(), sede.getId())
                .orElseThrow(() -> new RuntimeException(
                        "Inventario de produccion insuficiente para " + producto.getNombre()
                ));

        if (inventario.getStockActual() < cantidad) {
            throw new RuntimeException("Stock de produccion insuficiente para " + producto.getNombre());
        }

        inventario.setStockActual(inventario.getStockActual() - cantidad);
        inventario.setDespachadoAcumulado(inventario.getDespachadoAcumulado() + cantidad);
        inventarioProduccionRepository.save(inventario);

        MovimientoProduccion movimiento = new MovimientoProduccion();
        movimiento.setProducto(producto);
        movimiento.setSede(sede);
        movimiento.setCliente(cliente);
        movimiento.setVendedor(vendedor);
        movimiento.setTipo(TipoMovimientoProduccion.DESPACHO);
        movimiento.setCantidad(cantidad);
        movimiento.setObservacion("Despacho por venta");

        movimientoProduccionRepository.save(movimiento);
    }

    @Override
    @Transactional
    public List<VentaResponseDTO> listarVentasPorVendedor(Long vendedorId) {
        return ventaRepository.findByVendedorCodigoAndAnuladoFalse(vendedorId)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Override
    @Transactional
    public List<VentaResponseDTO> listarVentasPorVendedorEntreFechas(
            Long vendedorId,
            LocalDateTime desde,
            LocalDateTime hasta
    ) {
        return ventaRepository
                .findByVendedorCodigoAndAnuladoFalseAndFechaBetween(vendedorId, desde, hasta)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Override
    @Transactional
    public List<VentaResponseDTO> listarVentasPorCorreoVendedor(String correoVendedor) {
        return ventaRepository.findByVendedorCorreoAndAnuladoFalseOrderByFechaDesc(correoVendedor)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Override
    @Transactional
    public List<VentaResponseDTO> listarVentasPorCorreoVendedorEntreFechas(
            String correoVendedor,
            LocalDateTime desde,
            LocalDateTime hasta
    ) {
        return ventaRepository
                .findByVendedorCorreoAndAnuladoFalseAndFechaBetweenOrderByFechaDesc(correoVendedor, desde, hasta)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Override
    @Transactional
    public List<VentaResponseDTO> listarVentasPorSede(Long sedeId) {
        return ventaRepository.findBySedeId(sedeId)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Override
    @Transactional
    public List<VentaResponseDTO> listarVentasPorSedeEntreFechas(
            Long sedeId,
            LocalDateTime desde,
            LocalDateTime hasta
    ) {
        return ventaRepository
                .findBySedeIdAndFechaBetween(sedeId, desde, hasta)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public VentaResponseDTO obtenerVentaPorId(Long ventaId) {
        Venta venta = ventaRepository.findDetalleById(ventaId)
                .orElseThrow(() -> new RuntimeException("Venta no encontrada"));

        return mapToResponse(venta);
    }

    @Override
    public VentaResponseDTO mapToResponse(Venta venta) {
        String nombreUsuario;
        if (venta.getVendedor() != null) {
            nombreUsuario = venta.getVendedor().getNombre();
        } else if (venta.getAdministrador() != null) {
            nombreUsuario = venta.getAdministrador().getNombre();
        } else {
            nombreUsuario = "Usuario desconocido";
        }

        return new VentaResponseDTO(
                venta.getId(),
                venta.getNumeroConsecutivo(),
                venta.getFecha(),
                venta.getTotal(),
                venta.getModoPago() != null ? venta.getModoPago().name() : null,
                obtenerMontoEfectivoVenta(venta),
                obtenerMontoTransferenciaVenta(venta),
                nombreUsuario,
                venta.getSede().getUbicacion(),
                venta.getCliente() != null ? venta.getCliente().getId() : null,
                venta.getCliente() != null ? venta.getCliente().getNombre() : null,
                ClienteDTO.desde(venta.getCliente()),
                venta.getAnulado(),
                !Boolean.TRUE.equals(venta.getAnulado()),
                venta.getDetalles().stream()
                        .map(d -> new DetalleVentaResponseDTO(
                                d.getProducto() != null ? d.getProducto().getCodigo() : null,
                                d.getProducto() != null ? d.getProducto().getNombre() : d.getNombreLibre(),
                                d.getCantidad(),
                                d.getPrecioUnitario(),
                                d.getSubtotal(),
                                d.getNombreLibre(),
                                d.getComplementos().stream().map(c -> new proyecto.dto.DetalleVentaComplementoDTO(
                                        c.getNombre(), c.getCantidad(), c.getPrecioUnitario(), c.getSubtotal()
                                )).toList()
                        ))
                        .toList(),
                Boolean.TRUE.equals(venta.getEsDomicilio()),
                venta.getDireccionDomicilio(),
                venta.getCostoDomicilio() != null ? venta.getCostoDomicilio() : 0.0,
                venta.getNombreRecibeDomicilio(),
                venta.getCelularRecibeDomicilio()
        );
    }

    private double procesarComplementos(DetalleVentaDTO dto, Producto producto, Sede sede, DetalleVenta detalle) {
        List<proyecto.dto.ComplementoSeleccionDTO> selecciones = dto.complementos() == null ? List.of() : dto.complementos();
        if (selecciones.isEmpty()) return 0D;
        boolean modulo = producto.getEmpresa() != null && Boolean.TRUE.equals(producto.getEmpresa().getComplementosHabilitados());
        if (!modulo || !Boolean.TRUE.equals(producto.getComplementosHabilitados())) {
            throw new RuntimeException("Los complementos no estan habilitados para este producto");
        }
        List<ProductoComplemento> permitidos = productoComplementoRepository.findByProductoCodigoAndActivoTrueOrderByNombreAsc(producto.getCodigo());
        int cupos = Math.max(0, producto.getComplementosGratis() == null ? 0 : producto.getComplementosGratis());
        double total = 0D;
        for (proyecto.dto.ComplementoSeleccionDTO seleccion : selecciones) {
            int cantidad = seleccion.cantidad() == null ? 0 : seleccion.cantidad();
            if (cantidad <= 0) throw new RuntimeException("La cantidad del topping debe ser mayor a cero");
            ProductoComplemento config = permitidos.stream().filter(c -> c.getId().equals(seleccion.complementoId())).findFirst()
                    .orElseThrow(() -> new RuntimeException("Topping no valido para " + producto.getNombre()));
            int gratis = Math.min(cupos, cantidad);
            cupos -= gratis;
            int cobrados = cantidad - gratis;
            double precio = config.getPrecioAdicional() == null ? 0D : config.getPrecioAdicional();
            double subtotal = cobrados * precio * dto.cantidad();
            double consumo = config.getCantidadConsumo() * cantidad * dto.cantidad();
            MateriaPrimaSede stock = materiaPrimaSedeRepository.findByMateriaPrimaCodigoAndSedeId(config.getMateriaPrima().getCodigo(), sede.getId())
                    .orElseThrow(() -> new RuntimeException("No hay " + config.getNombre() + " en esta sede"));
            if (stock.getCantidadActualMl() < consumo) throw new RuntimeException("Materia prima insuficiente: " + config.getNombre());
            stock.consumirVenta(consumo, producto);
            materiaPrimaSedeRepository.save(stock);
            DetalleVentaComplemento guardado = new DetalleVentaComplemento();
            guardado.setDetalleVenta(detalle); guardado.setComplemento(config); guardado.setNombre(config.getNombre());
            guardado.setCantidad(cantidad); guardado.setPrecioUnitario(precio); guardado.setSubtotal(subtotal);
            detalle.getComplementos().add(guardado);
            total += subtotal;
        }
        return total;
    }

    private String textoOpcional(String valor) {
        return valor == null || valor.isBlank() ? null : valor.trim();
    }

    private boolean textoPresente(String valor) {
        return textoOpcional(valor) != null;
    }

    private String primerTexto(String principal, String respaldo) {
        String limpio = textoOpcional(principal);
        return limpio != null ? limpio : textoOpcional(respaldo);
    }

    private Long siguienteConsecutivoPorSede(Long sedeId) {
        return ventaRepository.findMaxNumeroConsecutivoBySedeId(sedeId) + 1;
    }

    @Override
    @Transactional
    public void anularVenta(Long ventaId) {
        Venta venta = ventaRepository.bloquearPorId(ventaId)
                .orElseThrow(() -> new RuntimeException("Venta no encontrada"));
        cambiarEstadoConInventario(venta, false);
    }


    @Override
    @Transactional
    public void cambiarEstadoVenta(Long ventaId, Boolean valido, Long empresaNit) {
        if (valido == null) {
            throw new RuntimeException("El estado de la venta es obligatorio");
        }

        Venta venta = ventaRepository.bloquearPorIdYEmpresa(ventaId, empresaNit)
                .orElseThrow(() -> new RuntimeException("Venta no encontrada para la empresa"));
        cambiarEstadoConInventario(venta, valido);
    }

    @Override
    @Transactional
    public void cambiarEstadoVentaSistema(Long ventaId, Boolean valido) {
        if (valido == null) {
            throw new RuntimeException("El estado de la venta es obligatorio");
        }

        Venta venta = ventaRepository.bloquearPorId(ventaId)
                .orElseThrow(() -> new RuntimeException("Venta no encontrada"));
        cambiarEstadoConInventario(venta, valido);
    }

    /**
     * Cambia el estado una sola vez y mantiene el inventario alineado con la venta.
     * Invalidar repone lo descontado; volver a validar realiza nuevamente el descuento.
     */
    private void cambiarEstadoConInventario(Venta venta, boolean valido) {
        boolean actualmenteValida = !Boolean.TRUE.equals(venta.getAnulado());
        if (actualmenteValida == valido) {
            return;
        }

        boolean ventaProduccion = esVendedorProduccion(venta.getVendedor());
        List<DetalleVenta> detalles = venta.getDetalles() == null ? List.of() : venta.getDetalles();
        for (DetalleVenta detalle : detalles) {
            Producto producto = detalle.getProducto();
            if (producto == null) {
                continue; // Los productos rapidos no administran existencias.
            }
            int cantidad = detalle.getCantidad() == null ? 0 : detalle.getCantidad();
            if (cantidad <= 0) {
                continue;
            }

            if (detalle.isControloStockAlVender()) {
                if (ventaProduccion) {
                    ajustarInventarioProduccionPorEstado(venta, producto, cantidad, valido);
                } else {
                    ajustarInventarioGeneralPorEstado(venta.getSede(), producto, cantidad, valido);
                }
            }
            ajustarComplementosPorEstado(venta.getSede(), detalle, producto, valido);
        }

        venta.setAnulado(!valido);
        ventaRepository.save(venta);
    }

    private void ajustarInventarioGeneralPorEstado(Sede sede, Producto producto, int cantidad, boolean validar) {
        if (producto.getMateriasPrimas() != null && !producto.getMateriasPrimas().isEmpty()) {
            for (ProductoMateriaPrima receta : producto.getMateriasPrimas()) {
                MateriaPrimaSede stock = materiaPrimaSedeRepository
                        .findByMateriaPrimaCodigoAndSedeId(receta.getMateriaPrima().getCodigo(), sede.getId())
                        .orElseThrow(() -> new RuntimeException(
                                "No hay " + receta.getMateriaPrima().getNombre() + " en esta sede"));
                double consumo = receta.getMlConsumidos() * cantidad;
                ajustarMateriaPrima(stock, consumo, producto, validar);
            }
        } else {
            Inventario inventario = inventarioRepository
                    .findVisibleByProductoCodigoAndSedeId(producto.getCodigo(), sede.getId())
                    .orElseThrow(() -> new RuntimeException("No hay inventario para " + producto.getNombre()));
            int nuevoStock = inventario.getStockActual() + (validar ? -cantidad : cantidad);
            if (nuevoStock < 0) {
                throw new RuntimeException("Stock insuficiente para volver a validar " + producto.getNombre());
            }
            inventario.cambiarStock(nuevoStock, validar ? tipoVenta(producto) : "ANULACION_VENTA",
                    validar ? "Venta marcada nuevamente como valida" : "Devolucion por venta invalida");
            inventarioRepository.save(inventario);
            if (producto.isControlaStock()) {
                notificacionStockMinimoService.evaluarYNotificar(inventario, inventario.getStockActual());
            }
        }

        registrarMovimientoEstado(sede, producto, cantidad, validar);
    }

    private void ajustarComplementosPorEstado(Sede sede, DetalleVenta detalle, Producto producto, boolean validar) {
        if (detalle.getComplementos() == null) return;
        for (DetalleVentaComplemento seleccionado : detalle.getComplementos()) {
            ProductoComplemento complemento = seleccionado.getComplemento();
            if (complemento == null || complemento.getMateriaPrima() == null) continue;
            int cantidadComplemento = seleccionado.getCantidad() == null ? 0 : seleccionado.getCantidad();
            int cantidadProducto = detalle.getCantidad() == null ? 0 : detalle.getCantidad();
            double consumo = complemento.getCantidadConsumo() * cantidadComplemento * cantidadProducto;
            MateriaPrimaSede stock = materiaPrimaSedeRepository
                    .findByMateriaPrimaCodigoAndSedeId(complemento.getMateriaPrima().getCodigo(), sede.getId())
                    .orElseThrow(() -> new RuntimeException("No hay " + seleccionado.getNombre() + " en esta sede"));
            ajustarMateriaPrima(stock, consumo, producto, validar);
        }
    }

    private void ajustarMateriaPrima(MateriaPrimaSede stock, double consumo, Producto producto, boolean validar) {
        double nuevaCantidad = stock.getCantidadActualMl() + (validar ? -consumo : consumo);
        if (nuevaCantidad < 0) {
            throw new RuntimeException("Materia prima insuficiente para volver a validar: "
                    + stock.getMateriaPrima().getNombre());
        }
        stock.cambiarStock(nuevaCantidad, validar ? tipoVenta(producto) : "ANULACION_VENTA",
                producto.getCodigo(), validar ? "Venta marcada nuevamente como valida" : "Devolucion por venta invalida");
        materiaPrimaSedeRepository.save(stock);
    }

    private void ajustarInventarioProduccionPorEstado(Venta venta, Producto producto, int cantidad, boolean validar) {
        InventarioProduccion inventario = inventarioProduccionRepository
                .findByProductoCodigoAndSedeId(producto.getCodigo(), venta.getSede().getId())
                .orElseThrow(() -> new RuntimeException("No hay inventario de produccion para " + producto.getNombre()));
        int nuevoStock = inventario.getStockActual() + (validar ? -cantidad : cantidad);
        if (nuevoStock < 0) {
            throw new RuntimeException("Stock de produccion insuficiente para volver a validar " + producto.getNombre());
        }
        inventario.setStockActual(nuevoStock);
        int despachado = inventario.getDespachadoAcumulado() == null ? 0 : inventario.getDespachadoAcumulado();
        inventario.setDespachadoAcumulado(Math.max(0, despachado + (validar ? cantidad : -cantidad)));
        inventarioProduccionRepository.save(inventario);

        MovimientoProduccion movimiento = new MovimientoProduccion();
        movimiento.setProducto(producto);
        movimiento.setSede(venta.getSede());
        movimiento.setCliente(venta.getCliente());
        movimiento.setVendedor(venta.getVendedor());
        movimiento.setTipo(validar ? TipoMovimientoProduccion.DESPACHO : TipoMovimientoProduccion.AJUSTE);
        movimiento.setCantidad(cantidad);
        movimiento.setObservacion(validar ? "Venta marcada nuevamente como valida" : "Devolucion por venta invalida");
        movimientoProduccionRepository.save(movimiento);
    }

    private void registrarMovimientoEstado(Sede sede, Producto producto, int cantidad, boolean validar) {
        MovimientoInventario movimiento = new MovimientoInventario();
        movimiento.setProducto(producto);
        movimiento.setSede(sede);
        movimiento.setTipo(validar ? TipoMovimiento.SALIDA : TipoMovimiento.ENTRADA);
        movimiento.setCantidad(cantidad);
        movimiento.setObservacion(validar ? "Venta marcada nuevamente como valida" : "Devolucion por venta invalida");
        movimiento.setFecha(ZonedDateTime.now(ZoneId.of("America/Bogota")).toLocalDateTime());
        movimientoInventarioRepository.save(movimiento);
    }

    private String tipoVenta(Producto producto) {
        return String.valueOf(producto.getNombre()).toLowerCase(java.util.Locale.ROOT).contains("combo")
                ? "VENTA_COMBO" : "VENTA_UNITARIA";
    }

    @Override
    @Transactional
    public List<VentaResponseDTO> listarVentasAnuladas(Long sedeId) {
        return ventaRepository
                .findBySedeIdAndAnuladoTrue(sedeId)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Override
    @Transactional
    public List<VentaResponseDTO> listarVentasAnuladasEntreFechas(
            Long sedeId,
            LocalDateTime desde,
            LocalDateTime hasta
    ) {
        return ventaRepository
                .findBySedeIdAndFechaBetweenAndAnuladoTrue(sedeId, desde, hasta)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    private int calcularStockDisponibleDesdeMateriaPrima(Producto producto, Sede sede) {
        int stock = Integer.MAX_VALUE;

        for (ProductoMateriaPrima pmp : producto.getMateriasPrimas()) {
            MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                    .findByMateriaPrimaCodigoAndSedeId(pmp.getMateriaPrima().getCodigo(), sede.getId())
                    .orElse(null);

            if (mpSede == null) {
                return 0;
            }

            int unidades = (int) Math.floor(mpSede.getCantidadActualMl() / pmp.getMlConsumidos());
            stock = Math.min(stock, unidades);
        }

        return stock == Integer.MAX_VALUE ? 0 : stock;
    }

    private boolean esVendedorProduccion(Vendedor vendedor) {
        return vendedor != null && vendedor.getTipoPerfil() == TipoPerfilVendedor.PRODUCCION;
    }

    private Empresa obtenerEmpresaVendedor(Vendedor vendedor) {
        if (vendedor.getEmpresa() != null) {
            return vendedor.getEmpresa();
        }

        if (vendedor.getSede() != null && vendedor.getSede().getEmpresa() != null) {
            return vendedor.getSede().getEmpresa();
        }

        throw new RuntimeException("El vendedor no tiene empresa asociada");
    }

    private void aplicarMontosPago(Venta venta, VentaRecuestDTO dto, double totalVenta, double costoDomicilio) {
        double montoEfectivo = 0.0;
        double montoTransferencia = 0.0;
        double totalCobrado = totalVenta + costoDomicilio;

        if (venta.getModoPago() == ModoPago.EFECTIVO) {
            montoEfectivo = totalVenta;
        } else if (venta.getModoPago() == ModoPago.TRANSFERENCIA) {
            montoTransferencia = totalVenta;
        } else if (venta.getModoPago() == ModoPago.MIXTO) {
            if (dto.montoEfectivo() == null || dto.montoTransferencia() == null) {
                throw new RuntimeException("Para pago mixto debes enviar montoEfectivo y montoTransferencia");
            }

            montoEfectivo = dto.montoEfectivo();
            montoTransferencia = dto.montoTransferencia();

            if (montoEfectivo <= 0 || montoTransferencia <= 0) {
                throw new RuntimeException("En pago mixto ambos montos deben ser mayores a 0");
            }

            if (Math.abs((montoEfectivo + montoTransferencia) - totalCobrado) > 0.01d) {
                throw new RuntimeException("La suma de efectivo y transferencia debe ser igual al total");
            }

            double domicilioPendiente = costoDomicilio;
            double descuentoEfectivo = Math.min(montoEfectivo, domicilioPendiente);
            montoEfectivo -= descuentoEfectivo;
            domicilioPendiente -= descuentoEfectivo;
            montoTransferencia = Math.max(0.0, montoTransferencia - domicilioPendiente);
        }

        venta.setMontoEfectivo(montoEfectivo);
        venta.setMontoTransferencia(montoTransferencia);
    }

    private Double obtenerMontoEfectivoVenta(Venta venta) {
        if (venta.getMontoEfectivo() != null) {
            return venta.getMontoEfectivo();
        }
        return venta.getModoPago() == ModoPago.EFECTIVO ? venta.getTotal() : 0.0;
    }

    private Double obtenerMontoTransferenciaVenta(Venta venta) {
        if (venta.getMontoTransferencia() != null) {
            return venta.getMontoTransferencia();
        }
        return venta.getModoPago() == ModoPago.TRANSFERENCIA ? venta.getTotal() : 0.0;
    }

    private Sede obtenerSedeDesdeVendedor(Vendedor vendedor) {
        if (vendedor.getSede() == null) {
            throw new RuntimeException("El perfil de produccion no tiene sede asociada");
        }
        return vendedor.getSede();
    }
}





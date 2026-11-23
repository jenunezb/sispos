package proyecto.servicios.implementacion;

import jakarta.transaction.Transactional;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;
import proyecto.dto.MovimientoInventarioDTO;
import proyecto.dto.ProductoActualizarDTO;
import proyecto.dto.ProductoCrearDTO;
import proyecto.dto.ProductoDTO;
import proyecto.dto.SedeControlStockDTO;
import proyecto.entidades.Administrador;
import proyecto.entidades.Empresa;
import proyecto.entidades.Inventario;
import proyecto.entidades.Producto;
import proyecto.entidades.Sede;
import proyecto.entidades.TipoMovimiento;
import proyecto.repositorios.InventarioRepository;
import proyecto.repositorios.InventarioProduccionRepository;
import proyecto.repositorios.ProductoRepository;
import proyecto.repositorios.SedeRepository;
import proyecto.servicios.interfaces.InventarioServicio;
import proyecto.servicios.interfaces.ProductoServicio;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class ProductoServicioImpl implements ProductoServicio {

    private final ProductoRepository productoRepository;
    private final InventarioRepository inventarioRepository;
    private final SedeRepository sedeRepository;
    private final InventarioServicio inventarioServicio;
    private final InventarioProduccionRepository inventarioProduccionRepository;
    private final AdministradorAccesoService administradorAccesoService;

    @Override
    @Transactional
    public ProductoDTO crearProducto(ProductoCrearDTO dto) {
        return crearProducto(dto, obtenerSede(dto.sedeId()));
    }

    @Override
    @Transactional
    public List<ProductoDTO> crearProductos(Long sedeId, List<ProductoCrearDTO> productos) {
        Sede sede = obtenerSede(sedeId);
        List<ProductoDTO> guardados = new ArrayList<>(productos.size());
        for (int indice = 0; indice < productos.size(); indice++) {
            ProductoCrearDTO dto = productos.get(indice);
            try {
                if (dto.sedeId() != null && !dto.sedeId().equals(sedeId)) {
                    throw new IllegalArgumentException("La sede debe coincidir con la del lote");
                }
                guardados.add(crearProducto(dto, sede));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Fila " + (indice + 1) + ": " + ex.getMessage(), ex);
            } catch (DataIntegrityViolationException ex) {
                throw new IllegalArgumentException(
                        "Fila " + (indice + 1) + ": No se pudo guardar el producto. Revisa los datos y el código de barras",
                        ex);
            }
        }
        return guardados;
    }

    private Sede obtenerSede(Long sedeId) {
        Sede sede = sedeRepository.findById(sedeId)
                .orElseThrow(() -> new IllegalArgumentException("Sede no encontrada"));
        if (sede.getEmpresa() == null) {
            throw new IllegalArgumentException("La sede no tiene una empresa asociada");
        }
        return sede;
    }

    private ProductoDTO crearProducto(ProductoCrearDTO dto, Sede sede) {
        Empresa empresa = sede.getEmpresa();
        int existencia = dto.existenciaInicial() == null ? 0 : dto.existenciaInicial().intValueExact();
        boolean controlaStock = !Boolean.FALSE.equals(dto.controlaStock());
        if (!controlaStock && existencia > 0) {
            throw new IllegalArgumentException("Un producto sin control de stock no admite existencia inicial");
        }

        Producto producto = new Producto();
        producto.setEmpresa(empresa);
        producto.setCodigoBarras(validarCodigoBarras(dto.codigoBarras(), empresa, null));
        producto.setNombre(dto.nombre());
        producto.setDescripcion(dto.descripcion());
        producto.setPrecioProduccion(dto.precioProduccion());
        producto.setPrecioVenta(dto.precioVenta());
        producto.setCategoria(dto.categoria());
        producto.setControlaStock(controlaStock);
        producto.setEstado(true);

        Producto guardado = productoRepository.save(producto);

        Inventario inventario = new Inventario();
        inventario.setProducto(guardado);
        inventario.setSede(sede);
        inventarioRepository.save(inventario);

        if (existencia > 0) {
            inventarioServicio.registrarMovimiento(new MovimientoInventarioDTO(
                    sede.getId(), guardado.getCodigo(), TipoMovimiento.ENTRADA, existencia, "Existencia inicial"));
        }

        return mapToDTO(guardado);
    }

    @Override
    @Transactional
    public void desactivarProducto(Long codigo) {

        Producto producto = productoRepository.findById(codigo)
                .orElseThrow(() -> new RuntimeException("Producto no encontrado"));

        producto.setActivo(false);

        productoRepository.save(producto);
    }

    @Override
    public List<ProductoDTO> listarProductos(Long empresaNit, Long sedeId) {

        List<Producto> productos = sedeId != null
                ? productoRepository.findActivosByEmpresaNitAndSedeIdOrderByCodigoAsc(empresaNit, sedeId)
                : productoRepository.findByActivoTrueAndEmpresaNitOrderByCodigoAsc(empresaNit);

        return productos
                .stream()
                .map(this::mapToDTO)
                .toList();
    }

    @Override
    @Transactional
    public ProductoDTO actualizarProducto(ProductoActualizarDTO dto) {
        return actualizarProducto(dto, null);
    }

    @Override
    @Transactional
    public ProductoDTO actualizarProducto(ProductoActualizarDTO dto, Administrador administrador) {
        Producto producto = productoRepository.findByCodigoForUpdate(dto.codigo())
                .orElseThrow(() -> new RuntimeException("Producto no encontrado"));

        if (dto.controlaStock() != null) {
            cambiarControlDeStock(producto, dto.controlaStock(), dto.existenciasPorSede(), administrador);
        }
        producto.setCodigoBarras(validarCodigoBarras(dto.codigoBarras(), producto.getEmpresa(), producto.getCodigo()));
        producto.setNombre(dto.nombre());
        producto.setDescripcion(dto.descripcion());
        producto.setPrecioProduccion(dto.precioProduccion());
        producto.setPrecioVenta(dto.precioVenta());
        producto.setCategoria(dto.categoria());
        producto.setEstado(dto.estado());

        Producto actualizado = productoRepository.save(producto);
        return mapToDTO(actualizado);
    }

    @Override
    @Transactional
    public List<SedeControlStockDTO> listarSedesControlStock(Long codigo, Administrador administrador) {
        Producto producto = productoRepository.findById(codigo)
                .orElseThrow(() -> new IllegalArgumentException("Producto no encontrado"));
        return inventariosParaControlStock(producto, administrador).stream()
                .map(inv -> new SedeControlStockDTO(inv.getSede().getId(), inv.getSede().getUbicacion(), inv.getStockActual()))
                .toList();
    }

    private void cambiarControlDeStock(Producto producto, boolean activar, Map<Long, BigDecimal> existencias,
                                      Administrador administrador) {
        List<Inventario> inventarios = inventariosParaControlStock(producto, administrador);
        if (producto.isControlaStock() == activar) {
            return;
        }
        if (!activar && (!producto.getMateriasPrimas().isEmpty()
                || inventarioProduccionRepository.existsByProductoCodigo(producto.getCodigo()))) {
            throw new IllegalArgumentException("El producto tiene receta o inventario de producción y requiere control de stock");
        }
        if (activar && (existencias == null || existencias.size() != inventarios.size()
                || inventarios.stream().anyMatch(inv -> existencias.get(inv.getSede().getId()) == null))) {
            throw new IllegalArgumentException("Confirma la existencia física de todas las sedes del producto");
        }
        for (Inventario inventario : inventarios) {
            if (activar) {
                inventario.registrarConteoDeReactivacion(existencias.get(inventario.getSede().getId()).intValueExact());
            }
            inventario.setAlertaStockMinimoActiva(false);
        }
        producto.setControlaStock(activar);
    }

    private List<Inventario> inventariosParaControlStock(Producto producto, Administrador administrador) {
        Empresa empresa = producto.getEmpresa();
        if (administrador == null || empresa == null || (!administrador.isEsSuperAdmin()
                && (administrador.getEmpresa() == null
                || !Objects.equals(empresa.getNit(), administrador.getEmpresa().getNit())))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No tienes acceso al control de stock de este producto");
        }
        List<Inventario> inventarios = inventarioRepository
                .findByProductoCodigoAndSedeEmpresaNitOrderBySedeIdAsc(producto.getCodigo(), empresa.getNit());
        if (inventarios.isEmpty()) {
            administradorAccesoService.validarAdministradorEmpresa(administrador);
        }
        inventarios.forEach(inv -> administradorAccesoService.validarAccesoASede(administrador, inv.getSede().getId()));
        return inventarios;
    }

    @Override
    public int importarProductosCsv(MultipartFile archivo, Long empresaNit) {
        if (archivo == null || archivo.isEmpty()) {
            throw new RuntimeException("El archivo CSV está vacío");
        }

        List<Sede> sedes = sedeRepository.findByEmpresaNit(empresaNit);
        if (sedes.isEmpty()) {
            throw new RuntimeException("La empresa no tiene sedes asociadas");
        }

        Sede sedePrincipal = sedes.get(0);

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(archivo.getInputStream(), StandardCharsets.UTF_8));
             CSVParser parser = CSVFormat.DEFAULT
                     .builder()
                     .setHeader()
                     .setSkipHeaderRecord(true)
                     .setTrim(true)
                     .build()
                     .parse(reader)) {

            int totalImportados = 0;

            for (CSVRecord record : parser) {
                String nombre = valor(record, "Nombre");
                if (nombre == null || nombre.isBlank()) {
                    continue;
                }

                Producto producto = new Producto();
                producto.setNombre(nombre);
                producto.setDescripcion(valor(record, "Descripcion"));
                producto.setPrecioProduccion(parseDouble(valor(record, "Precio Produccion")));
                producto.setPrecioVenta(parseDouble(valor(record, "Precio Venta")));
                producto.setEstado(parseEstado(valor(record, "Estado")));
                producto.setCategoria(null);
                producto.setEmpresa(sedePrincipal.getEmpresa());

                Producto guardado = productoRepository.save(producto);

                Inventario inventario = new Inventario();
                inventario.setProducto(guardado);
                inventario.setSede(sedePrincipal);
                inventario.setEntradas(0);
                inventario.setSalidas(0);
                inventario.setPerdidas(0);
                inventario.setStockActual(0);
                inventarioRepository.save(inventario);

                totalImportados++;
            }

            return totalImportados;
        } catch (IOException e) {
            throw new RuntimeException("No fue posible leer el archivo CSV", e);
        }
    }

    private String valor(CSVRecord record, String columna) {
        if (!record.isMapped(columna)) {
            return null;
        }

        String valor = record.get(columna);
        return valor == null ? null : valor.trim();
    }

    private Double parseDouble(String valor) {
        if (valor == null || valor.isBlank()) {
            return 0D;
        }

        return Double.parseDouble(valor.replace(",", "."));
    }

    private Boolean parseEstado(String estado) {
        if (estado == null || estado.isBlank()) {
            return true;
        }

        return estado.equalsIgnoreCase("activo") || estado.equalsIgnoreCase("true");
    }

    @Override
    public ProductoDTO obtenerProductoPorCodigo(Long codigo) {
        Producto producto = productoRepository.findById(codigo)
                .orElseThrow(() -> new RuntimeException("Producto no encontrado"));
        return mapToDTO(producto);
    }

    private String validarCodigoBarras(String valor, Empresa empresa, Long productoId) {
        if (valor == null || valor.isBlank()) return null;
        String codigo = valor.trim();
        if (codigo.length() > 100 || codigo.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Código de barras inválido: máximo 100 caracteres sin caracteres de control");
        }
        if (empresa == null) throw new IllegalArgumentException("El producto no tiene empresa asociada");
        productoRepository.findByEmpresaNitAndCodigoBarras(empresa.getNit(), codigo)
                .filter(p -> !java.util.Objects.equals(p.getCodigo(), productoId))
                .ifPresent(p -> { throw new IllegalArgumentException("El código de barras ya pertenece a otro producto de la empresa"); });
        return codigo;
    }

    private ProductoDTO mapToDTO(Producto producto) {
        return new ProductoDTO(
                producto.getCodigo(),
                producto.getNombre(),
                producto.getDescripcion(),
                producto.getPrecioProduccion(),
                producto.getPrecioVenta(),
                producto.getCategoria(),
                producto.getEstado(),
                producto.getCodigoBarras(),
                producto.isControlaStock()
        );
    }
}
